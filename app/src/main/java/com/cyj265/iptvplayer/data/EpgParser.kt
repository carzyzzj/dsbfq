package com.cyj265.iptvplayer.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * 解析 XMLTV (EPG) 数据。
 *
 * 支持流式解析（推荐，大文件不占内存）；时间窗过滤只保留当前关心的时段。
 */
object EpgParser {

    /** 单次解析最多保留的节目条数，防止异常节目单把内存吃穿 */
    private const val MAX_PROGRAMS = 120_000

    /**
     * SimpleDateFormat 非线程安全，用 ThreadLocal 复用；
     * 原先每条节目 new 2~3 个实例，上万条节目会产生数万次对象分配。
     */
    private val localFmt = object : ThreadLocal<Array<SimpleDateFormat>>() {
        override fun initialValue(): Array<SimpleDateFormat> = arrayOf(
            SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US),
            SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        )
    }

    private val utcFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
    }

    private val utcSuffixRegex = Regex("\\s*\\+0000$")

    data class EpgData(
        val channelNames: Map<String, String>,
        val programs: List<EpgProgram>
    )

    fun parse(content: String): EpgData = parse(StringReader(content), 0L, Long.MAX_VALUE)

    /**
     * 流式解析。
     * @param windowStart/windowEnd 只保留结束时间不早于 windowStart、开始时间不晚于 windowEnd 的节目；
     *        传 0 / Long.MAX_VALUE 表示不过滤。
     */
    fun parse(input: InputStream, windowStart: Long, windowEnd: Long): EpgData =
        parse(InputStreamReader(input, Charsets.UTF_8), windowStart, windowEnd)

    private fun parse(reader: Reader, windowStart: Long, windowEnd: Long): EpgData {
        val channelNames = HashMap<String, String>()
        val programs = ArrayList<EpgProgram>()

        try {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = false
            val parser = factory.newPullParser()
            parser.setInput(reader)

            var event = parser.eventType
            var currentChannelId: String? = null
            var currentStart = 0L
            var currentEnd = 0L
            var currentTitle = ""
            var currentDesc = ""
            var inProgramme = false
            var inTitle = false
            var inDesc = false

            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name) {
                            "channel" -> {
                                currentChannelId = parser.getAttributeValue(null, "id")
                            }
                            "display-name" -> {
                                if (currentChannelId != null) {
                                    val text = parser.nextText()
                                    if (!channelNames.containsKey(currentChannelId)) {
                                        channelNames[currentChannelId!!] = text
                                    }
                                }
                            }
                            "programme" -> {
                                inProgramme = true
                                currentChannelId = parser.getAttributeValue(null, "channel") ?: ""
                                currentStart = parseDate(parser.getAttributeValue(null, "start"))
                                currentEnd = parseDate(parser.getAttributeValue(null, "stop"))
                            }
                            "title" -> if (inProgramme) inTitle = true
                            "desc" -> if (inProgramme) inDesc = true
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inTitle) currentTitle += parser.text ?: ""
                        if (inDesc) currentDesc += parser.text ?: ""
                    }
                    XmlPullParser.END_TAG -> {
                        when (parser.name) {
                            "title" -> inTitle = false
                            "desc" -> inDesc = false
                            "programme" -> {
                                val id = currentChannelId
                                val inWindow = currentEnd <= 0 || currentEnd >= windowStart
                                if (id != null && currentStart > 0 && inWindow &&
                                    currentStart <= windowEnd && programs.size < MAX_PROGRAMS
                                ) {
                                    programs.add(
                                        EpgProgram(
                                            channelId = id,
                                            start = currentStart,
                                            end = currentEnd,
                                            title = currentTitle.trim(),
                                            description = currentDesc.trim()
                                        )
                                    )
                                }
                                inProgramme = false
                                currentChannelId = null
                                currentTitle = ""
                                currentDesc = ""
                            }
                        }
                    }
                }
                event = parser.next()
            }
        } catch (ignored: Exception) {
            // 解析失败返回已收集部分
        }

        return EpgData(channelNames, programs)
    }

    private fun parseDate(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val s = raw.trim()
        val fmts = localFmt.get()!!
        try {
            synchronized(fmts[0]) { fmts[0].parse(s)?.let { return it.time } }
        } catch (ignored: Exception) {
        }
        try {
            synchronized(fmts[1]) { fmts[1].parse(s)?.let { return it.time } }
        } catch (ignored: Exception) {
        }
        // 兜底：去掉 +0000 后缀按 UTC 解析
        try {
            val fixed = s.replace(utcSuffixRegex, "")
            val fmt = utcFmt.get()!!
            synchronized(fmt) { fmt.parse(fixed)?.let { return it.time } }
        } catch (ignored: Exception) {
        }
        return 0L
    }
}
