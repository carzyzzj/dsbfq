package com.cyj265.iptvplayer.data

import java.util.regex.Pattern

/**
 * 解析 M3U / M3U8 播放列表，或 TXT 播放列表（自动识别）。
 *
 * v1.7.1 起：解析完成后按（分组, 频道名）合并同名单频道为多线路，
 * 播放列表里重复出现的同名频道（如多个 CCTV1 源）只显示一个条目。
 */
object PlaylistParser {

    private val EXTINF_PATTERN = Pattern.compile(
        "#EXTINF:([^,]*),(.*)"
    )

    /** 频道属性正则：只编译一次（旧实现每个频道每个属性都 Pattern.compile 一次） */
    private val GROUP_PATTERN = Pattern.compile("group-title\\s*=\\s*\"([^\"]*)\"")
    private val LOGO_PATTERN = Pattern.compile("tvg-logo\\s*=\\s*\"([^\"]*)\"")
    private val TVG_ID_PATTERN = Pattern.compile("tvg-id\\s*=\\s*\"([^\"]*)\"")

    /**
     * 多线路后缀：源里常见 "CCTV1 线路2"、"CCTV1(线路3)"、"CCTV1【线路4】" 等写法，
     * 这些条目本质是同一频道的不同播放线路，合并时先把后缀去掉再做名称归一化。
     */
    private val LINE_SUFFIX_PATTERN = Pattern.compile(
        """[\s\-_·・]*[(\[【]?\s*线路\s*[0-9０-９一二三四五六七八九十]+\s*[)\]】]?\s*$"""
    )

    /**
     * 分隔符+序号后缀：如 "咪咕直播4K-1"、"频道_2"、"CCTV-1"。
     * 要求序号前必须有空格/横杠/下划线等分隔符，避免误删 "CCTV1"、"CETV1"、"TV4"
     * 这类数字本身就是频道名一部分的情况。
     */
    private val SEP_INDEX_SUFFIX_PATTERN = Pattern.compile(
        """[\s\-_·・]+[(\[【]?[0-9０-９]{1,2}[)\]】]?\s*$"""
    )

    /**
     * 从 M3U 内容中提取 #EXTM3U 头部的 url-tvg="..." 属性（EPG 节目单地址）。
     * 支持多个 url-tvg（空格分隔）；返回去重后的地址列表，找不到返回空列表。
     */
    fun extractEpgUrls(content: String): List<String> {
        try {
            for (rawLine in content.split("\n", "\r\n")) {
                val line = rawLine.trim()
                if (!line.startsWith("#EXTM3U")) continue
                val urls = LinkedHashSet<String>()
                val m = Pattern.compile("(?:url-tvg|x-tvg-url)\\s*=\\s*\"([^\"]*)\"").matcher(line)
                while (m.find()) {
                    val value = m.group(1)?.trim() ?: ""
                    if (value.isNotEmpty() && value.startsWith("http")) urls.add(value)
                }
                return urls.toList()
            }
        } catch (ignored: Exception) {
        }
        return emptyList()
    }

    fun parseAuto(content: String): List<Channel> {
        val trimmed = content.trimStart()
        val raw = if (trimmed.startsWith("#EXTM3U") || trimmed.startsWith("#EXTINF")) {
            parseRaw(content)
        } else {
            parseTxtRaw(content)
        }
        return mergeChannels(raw)
    }

    /**
     * 解析 TXT 播放列表。常见格式：
     *  频道名,http://...
     *  频道名，http://...（中文逗号）
     *  纯 URL 行（自动用序号命名）
     */
    private fun parseTxtRaw(content: String): List<Channel> {
        val channels = ArrayList<Channel>()
        var index = 0
        for (raw in content.split("\n", "\r\n")) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue

            var name: String
            var url: String

            val enIdx = line.lastIndexOf(',')
            val cnIdx = line.lastIndexOf('，')
            val sepIdx = if (cnIdx > enIdx) cnIdx else enIdx

            if (sepIdx > 0) {
                name = line.substring(0, sepIdx).trim()
                url = line.substring(sepIdx + 1).trim()
                if (!url.startsWith("http")) {
                    // 分隔符右边不是 URL，可能是 "url,name" 格式
                    val u = name
                    val n = url
                    if (u.startsWith("http")) {
                        name = if (n.isEmpty()) "频道 ${index + 1}" else n
                        url = u
                    } else {
                        continue
                    }
                }
            } else if (line.startsWith("http")) {
                url = line
                name = "频道 ${index + 1}"
            } else {
                // 尝试空格/Tab 分隔：name url
                // 【修复】不能用第一个空格/制表符切分：频道名本身常含空格
                // （如 "CCTV5+ 体育"、"凤凰卫视 中文台"），会被误当成分隔符，
                // 导致整行被丢弃。改为定位行内第一个 http(s):// 的位置：
                // 其前为频道名，其后为 URL（从 http 起点取，保留完整协议头）。
                var httpIdx = line.indexOf("http://")
                if (httpIdx < 0) httpIdx = line.indexOf("https://")
                if (httpIdx > 0) {
                    name = line.substring(0, httpIdx).trim()
                    url = line.substring(httpIdx).trim()
                } else {
                    continue
                }
            }

            if (!url.startsWith("http")) continue
            if (name.isEmpty()) name = "频道 ${index + 1}"

            channels.add(
                Channel.from(
                    m3uIndex = index++,
                    name = name,
                    url = url,
                    group = "本地列表",
                    logo = "",
                    tvgId = name
                )
            )
        }
        return channels
    }

    private fun parseRaw(content: String): List<Channel> {
        val channels = ArrayList<Channel>()
        val lines = content.split("\n", "\r\n")
        var pendingName = ""
        var pendingGroup = ""
        var pendingLogo = ""
        var pendingTvgId = ""
        var pendingUrls = LinkedHashSet<String>()
        var index = 0

        fun flushPending() {
            if (pendingName.isNotEmpty() && pendingUrls.isNotEmpty()) {
                val tvgId = if (pendingTvgId.isEmpty()) pendingName else pendingTvgId
                val urls = pendingUrls.toList()
                channels.add(
                    Channel(
                        id = "ch-$index-${urls[0].hashCode()}",
                        name = pendingName,
                        url = urls[0],
                        group = if (pendingGroup.isEmpty()) "未分组" else pendingGroup,
                        logo = pendingLogo,
                        tvgId = tvgId,
                        sources = urls
                    )
                )
                index++
            }
            pendingName = ""
            pendingGroup = ""
            pendingLogo = ""
            pendingTvgId = ""
            pendingUrls = LinkedHashSet()
        }

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF")) {
                // 新频道开始：先 flush 上一个频道的所有线路
                flushPending()
                val m = EXTINF_PATTERN.matcher(line)
                if (m.matches()) {
                    val attrs = m.group(1) ?: ""
                    pendingName = m.group(2) ?: ""
                    pendingGroup = extractAttr(attrs, GROUP_PATTERN)
                    pendingLogo = extractAttr(attrs, LOGO_PATTERN)
                    pendingTvgId = extractAttr(attrs, TVG_ID_PATTERN)
                }
            } else if (!line.startsWith("#")) {
                // 频道流地址：收集到当前频道的线路列表（支持连续多个URL），LinkedHashSet 自动去重
                if (pendingName.isNotEmpty() && line.startsWith("http")) {
                    pendingUrls.add(line)
                }
            }
            // 其他 # 开头的行（#EXTM3U / #EXTVLCOPT 等）直接忽略
        }
        // flush 最后一个频道
        flushPending()
        return channels
    }

    /**
     * 按「规范化频道名」合并同名频道（**跨分组**），URL 列表按出现顺序保留。
     *
     * 很多源把同一个频道放在多个分组里（如「CCTV5体育」同时出现在 体育 / 央视 / 央视频，
     * 「广东卫视」同时出现在 卫视 / 央视频 / 广东），旧逻辑用 (分组, 名称) 作 key，
     * 结果同一频道被拆成 3 个单线路条目，线路永远整合不到一起。
     * 现在跨分组合并，并把出现过的所有分组记进 groups，各分组下仍能看到该频道。
     */
    private fun mergeChannels(raw: List<Channel>): List<Channel> {
        if (raw.isEmpty()) return raw
        // 用 LinkedHashSet 去重：旧实现 List.contains 在频道多时是 O(n²)
        val urlsByKey = LinkedHashMap<String, LinkedHashSet<String>>()
        val groupsByKey = LinkedHashMap<String, LinkedHashSet<String>>()
        val metaByKey = LinkedHashMap<String, Channel>()
        val displayNameByKey = LinkedHashMap<String, String>()

        for (c in raw) {
            val key = mergeKey(c.name)
            if (key.isEmpty()) continue
            val urls = urlsByKey.getOrPut(key) { LinkedHashSet() }
            // 关键修复：合并时要把 c.sources（多线路）全部收集，不能只取 c.url
            val srcList = if (c.sources.isEmpty()) listOf(c.url) else c.sources
            urls.addAll(srcList)
            val groups = groupsByKey.getOrPut(key) { LinkedHashSet() }
            for (g in c.groups) {
                if (g.isNotEmpty()) groups.add(g)
            }
            // 元数据（logo/tvgId/展示名）优先取不带“线路N”后缀的主条目，
            // 避免源把“线路2”排在最前时，频道名/图标/EPG id 都退化成线路条目。
            val isLineVariant = normalizeName(c.name) != key
            val prevMeta = metaByKey[key]
            if (prevMeta == null) {
                metaByKey[key] = c
                displayNameByKey[key] = c.name.trim()
            } else if (normalizeName(prevMeta.name) != key && !isLineVariant) {
                metaByKey[key] = c
                displayNameByKey[key] = c.name.trim()
            }
        }

        val out = ArrayList<Channel>(urlsByKey.size)
        for ((key, urlSet) in urlsByKey) {
            if (urlSet.isEmpty()) continue
            val urls = urlSet.toList()
            val base = metaByKey[key] ?: continue
            val groups = groupsByKey[key]?.toList().orEmpty()
            val primaryGroup = groups.firstOrNull() ?: base.group
            // id 只依赖规范化名称，保证重新导入源后收藏/顺序/隐藏状态仍然对得上
            val stableId = "ch-" + key.hashCode().toString(16)
            out.add(
                Channel(
                    id = stableId,
                    name = (displayNameByKey[key] ?: base.name).trim(),
                    url = urls[0],
                    group = primaryGroup,
                    logo = base.logo,
                    tvgId = base.tvgId,
                    sources = urls.toList(),
                    groups = if (groups.isEmpty()) listOf(primaryGroup) else groups
                )
            )
        }
        return out
    }

    /**
     * 合并用的频道键：先剥掉「线路N」「-N」等多线路后缀，再做 [normalizeName]。
     * 这样 "CCTV1"、"CCTV1 线路2"、"CCTV1 线路3" 会得到同一个键，被合并成一个多线路频道。
     */
    fun mergeKey(name: String): String {
        var base = name.trim()
        base = LINE_SUFFIX_PATTERN.matcher(base).replaceAll("")
        base = SEP_INDEX_SUFFIX_PATTERN.matcher(base).replaceAll("")
        return normalizeName(base)
    }

    /**
     * 频道名规范化：去空格、去连线/点号、全角转半角、统一大小写。
     * 只做到这一步——「高清」「4K」这类后缀保留，避免把不同画质的频道并成一条。
     */
    fun normalizeName(name: String): String {
        val sb = StringBuilder(name.length)
        for (ch in name) {
            var c = ch
            when {
                c == '　' || c.isWhitespace() -> continue
                c == '－' || c == '—' || c == '–' || c == '-' || c == '_' || c == '·' || c == '・' -> continue
                c == '＋' -> c = '+'
                c == '（' -> c = '('
                c == '）' -> c = ')'
                c in 'Ａ'..'Ｚ' -> c = 'A' + (c - 'Ａ')
                c in 'ａ'..'ｚ' -> c = 'a' + (c - 'ａ')
                c in '０'..'９' -> c = '0' + (c - '０')
            }
            sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    private fun extractAttr(attrText: String, pattern: Pattern): String {
        val m = pattern.matcher(attrText)
        return if (m.find()) m.group(1) else ""
    }
}
