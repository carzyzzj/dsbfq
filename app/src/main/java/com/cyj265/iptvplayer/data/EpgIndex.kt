package com.cyj265.iptvplayer.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * EPG 索引与节目文本生成。
 *
 * 从 MainActivity 里抽出来的纯逻辑：只做「频道 ↔ 节目」的匹配和文本拼装，
 * 不碰任何界面控件，因此可以单独测，Activity 只剩调用与刷新。
 */
object EpgIndex {

    /**
     * 频道名归一化：小写、去符号空格、去画质后缀（极清/高清/4K…），用于 EPG 模糊匹配。
     *
     * 注意：正则与后缀表必须静态预编译。旧实现每次调用都 Regex(...) → Pattern.compile()，
     * 而索引数千条节目时会触发数千次正则编译，曾在 onCreate 主线程造成启动 ANR。
     */
    private val NAME_CLEAN = Regex("[^a-z0-9\u4e00-\u9fa5]")
    private val QUALITY_SUFFIXES = listOf(
        "极清", "超清", "高清", "标清", "流畅", "原画", "蓝光",
        "4k", "8k", "uhd", "fhd", "hd", "sd", "2160p", "1080p", "720p"
    )

    /** HH:mm 格式化：SimpleDateFormat 非线程安全，按线程各持一份 */
    private val timeFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    }

    fun normalizeName(name: String): String {
        var s = name.trim().lowercase(Locale.getDefault())
        s = NAME_CLEAN.replace(s, "")
        for (suffix in QUALITY_SUFFIXES) {
            s = s.removeSuffix(suffix)
        }
        return s
    }

    /**
     * 建立「频道 ID → 该频道节目列表（按开始时间排序）」的索引。
     * 匹配优先级：tvgId / 频道名精确 → 归一化名称（覆盖「CCTV1 高清」这类后缀差异）。
     */
    fun index(data: EpgParser.EpgData, channels: List<Channel>): Map<String, List<EpgProgram>> {
        val map = HashMap<String, List<EpgProgram>>()
        val byName = HashMap<String, MutableList<EpgProgram>>()
        val byNorm = HashMap<String, MutableList<EpgProgram>>()
        for (p in data.programs) {
            byName.getOrPut(p.channelId) { ArrayList() }.add(p)
        }
        // 只对「不同的 channelId」归一化一次：数千条节目通常只对应约百个频道，
        // 避免逐条节目重复做字符串归一化。
        for ((channelId, list) in byName) {
            byNorm.getOrPut(normalizeName(channelId)) { ArrayList() }.addAll(list)
        }
        for (ch in channels) {
            // 1) 精确匹配 tvgId / 频道名
            var list = byName[ch.tvgId] ?: byName[ch.name]
            // 2) 归一化匹配（覆盖「频道名带画质后缀」的常见情况）
            if (list == null) {
                list = byNorm[normalizeName(ch.name)]
            }
            if (list != null) map[ch.id] = list.sortedBy { it.start }
        }
        return map
    }

    /** 频道列表副行文本：channelId -> "▶ 节目名  [HH:mm-HH:mm]" */
    fun nowMap(
        channels: List<Channel>,
        programs: Map<String, List<EpgProgram>>,
        now: Long = System.currentTimeMillis()
    ): Map<String, String> {
        val map = HashMap<String, String>()
        for (ch in channels) {
            val list = programs[ch.id] ?: continue
            val cur = list.firstOrNull { now in it.start until it.end } ?: continue
            val fmt = timeFmt.get()!!
            map[ch.id] = "▶ ${cur.title}  [${fmt.format(Date(cur.start))}-${fmt.format(Date(cur.end))}]"
        }
        return map
    }

    /** 频道列表第三行文本：channelId -> "◷ 下一个节目  [HH:mm-HH:mm]" */
    fun nextMap(
        channels: List<Channel>,
        programs: Map<String, List<EpgProgram>>,
        now: Long = System.currentTimeMillis()
    ): Map<String, String> {
        val map = HashMap<String, String>()
        for (ch in channels) {
            val list = programs[ch.id] ?: continue
            val next = list.firstOrNull { it.start >= now } ?: continue
            val fmt = timeFmt.get()!!
            map[ch.id] = "◷ ${next.title}  [${fmt.format(Date(next.start))}-${fmt.format(Date(next.end))}]"
        }
        return map
    }
}