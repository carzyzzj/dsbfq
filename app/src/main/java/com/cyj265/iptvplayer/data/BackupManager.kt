package com.cyj265.iptvplayer.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 配置备份 / 恢复。
 *
 * 从 MainActivity 里抽出来：这里只做「JSON ↔ 配置仓库」的纯映射，不碰任何控件。
 * Activity 只负责调用 + 拿到结果后刷新界面，这样备份逻辑可以单独测试，
 * 也不会再把 5000 行的界面类撑得更大。
 */
class BackupManager(context: Context, private val repository: PlaylistRepository) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 恢复后需要由界面层应用的字段（其余配置已在 parse 里直接写回仓库和偏好） */
    data class Restored(
        val favorites: Set<String>,
        /** 需要重建播放器的解码方式，null 表示备份里没有或值不合法 */
        val decoderMode: String?
    )

    /** 组装备份 JSON：直播源 + 当前源 + EPG + 收藏 + 全部偏好 + 隐藏与排序 */
    fun build(favorites: Set<String>, decoderMode: String): JSONObject {
        val json = JSONObject()
        json.put("app", BACKUP_APP_ID)
        json.put("version", 1)
        json.put("exportedAt", System.currentTimeMillis())

        val sourcesArr = JSONArray()
        for (s in repository.getSources()) sourcesArr.put(s)
        json.put("sources", sourcesArr)
        json.put("activeSourceIndex", repository.activeSourceIndex)

        val epgArr = JSONArray()
        for (e in repository.getEpgUrls()) epgArr.put(e)
        json.put("epgUrls", epgArr)

        val favArr = JSONArray()
        for (f in favorites) favArr.put(f)
        json.put("favorites", favArr)

        val p = JSONObject()
        p.put("aspectRatio", repository.aspectRatio)
        p.put("autoResume", repository.autoResume)
        p.put("autoHideOverlay", repository.autoHideOverlay)
        p.put("sleepTimerMinutes", repository.sleepTimerMinutes)
        p.put("autoBoot", repository.autoBoot)
        p.put("wakeRefresh", repository.wakeRefresh)
        p.put("autoFailover", repository.autoFailover)
        p.put("proxyEnabled", prefs.getBoolean(KEY_PROXY_ENABLED, false))
        p.put("proxyMode", prefs.getString(KEY_PROXY_MODE, "off") ?: "off")
        p.put("proxyCustom", prefs.getString(KEY_PROXY_CUSTOM, "") ?: "")
        p.put("switchTimeoutSec", repository.switchTimeoutSec)
        p.put("showClock", repository.showClock)
        p.put("showSpeed", repository.showSpeed)
        p.put("reverseZap", repository.reverseZap)
        p.put("crossCategory", repository.crossCategory)
        p.put("epgEnabled", repository.epgEnabled)
        p.put("epgRefreshHours", repository.epgRefreshHours)
        p.put("autoSelectFastest", repository.autoSelectFastest)
        // 解码方式是用户最常调的设置，也要跟着走
        p.put("decoderMode", decoderMode)
        p.put("rememberGroup", prefs.getBoolean("remember_group", false))
        prefs.getString("last_group", null)?.let { p.put("lastGroup", it) }
        json.put("prefs", p)

        json.put("lastChannelId", repository.lastChannelId ?: "")

        val collapsedArr = JSONArray()
        for (g in repository.getCollapsedGroups()) collapsedArr.put(g)
        json.put("collapsedGroups", collapsedArr)

        // 隐藏 / 排序 / 节目收藏：换机恢复后应保持原样
        val hiddenGroupArr = JSONArray()
        for (g in repository.hiddenGroups) hiddenGroupArr.put(g)
        json.put("hiddenGroups", hiddenGroupArr)

        val hiddenChannelArr = JSONArray()
        for (c in repository.hiddenChannels) hiddenChannelArr.put(c)
        json.put("hiddenChannels", hiddenChannelArr)

        val orderArr = JSONArray()
        for (c in repository.channelOrder) orderArr.put(c)
        json.put("channelOrder", orderArr)

        val groupOrderArr = JSONArray()
        for (g in repository.groupOrder) groupOrderArr.put(g)
        json.put("groupOrder", groupOrderArr)

        json.put("programFavorites", repository.programFavorites)
        return json
    }

    /**
     * 把备份 JSON 写回配置。文件不属于本应用或格式损坏时返回 null。
     * 耗时操作（解析 + 落盘），调用方应在子线程执行。
     */
    fun parse(text: String): Restored? {
        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            return null
        }
        if (json.optString("app") !in BACKUP_APP_IDS) return null

        // 直播源与当前源
        val sources = mutableListOf<String>()
        json.optJSONArray("sources")?.let { arr ->
            for (i in 0 until arr.length()) sources.add(arr.getString(i))
        }
        if (sources.isNotEmpty()) {
            repository.saveSources(sources)
            repository.activeSourceIndex =
                json.optInt("activeSourceIndex", 0).coerceIn(0, sources.size - 1)
        }

        // EPG 地址
        val epgUrls = mutableListOf<String>()
        json.optJSONArray("epgUrls")?.let { arr ->
            for (i in 0 until arr.length()) epgUrls.add(arr.getString(i))
        }
        repository.setEpgUrls(epgUrls)

        // 收藏
        val favs = mutableSetOf<String>()
        json.optJSONArray("favorites")?.let { arr ->
            for (i in 0 until arr.length()) favs.add(arr.getString(i))
        }
        repository.setFavorites(favs)

        // 偏好
        var decoderMode: String? = null
        json.optJSONObject("prefs")?.let { p ->
            p.optString("aspectRatio").takeIf { it.isNotEmpty() }?.let { repository.aspectRatio = it }
            p.optString("autoResume").takeIf { it.isNotEmpty() }?.let { repository.autoResume = it.toBoolean() }
            p.optString("autoHideOverlay").takeIf { it.isNotEmpty() }?.let { repository.autoHideOverlay = it.toBoolean() }
            p.optString("sleepTimerMinutes").takeIf { it.isNotEmpty() }?.let { repository.sleepTimerMinutes = it.toIntOrNull() ?: repository.sleepTimerMinutes }
            p.optString("autoBoot").takeIf { it.isNotEmpty() }?.let { repository.autoBoot = it.toBoolean() }
            p.optString("wakeRefresh").takeIf { it.isNotEmpty() }?.let { repository.wakeRefresh = it.toBoolean() }
            p.optString("autoFailover").takeIf { it.isNotEmpty() }?.let { repository.autoFailover = it.toBoolean() }

            val editor = prefs.edit()
            p.optString("proxyEnabled").takeIf { it.isNotEmpty() }?.let { editor.putBoolean(KEY_PROXY_ENABLED, it.toBoolean()) }
            p.optString("proxyMode").takeIf { it.isNotEmpty() }?.let { editor.putString(KEY_PROXY_MODE, it) }
            if (p.has("proxyCustom")) editor.putString(KEY_PROXY_CUSTOM, p.optString("proxyCustom"))
            editor.apply()

            p.optString("switchTimeoutSec").takeIf { it.isNotEmpty() }?.let { v -> v.toIntOrNull()?.let { repository.switchTimeoutSec = it } }
            p.optString("showClock").takeIf { it.isNotEmpty() }?.let { repository.showClock = it.toBoolean() }
            p.optString("showSpeed").takeIf { it.isNotEmpty() }?.let { repository.showSpeed = it.toBoolean() }
            p.optString("reverseZap").takeIf { it.isNotEmpty() }?.let { repository.reverseZap = it.toBoolean() }
            p.optString("crossCategory").takeIf { it.isNotEmpty() }?.let { repository.crossCategory = it.toBoolean() }
            p.optString("epgEnabled").takeIf { it.isNotEmpty() }?.let { repository.epgEnabled = it.toBoolean() }
            p.optString("epgRefreshHours").takeIf { it.isNotEmpty() }?.let { v -> v.toIntOrNull()?.let { repository.epgRefreshHours = it } }
            p.optString("autoSelectFastest").takeIf { it.isNotEmpty() }?.let { repository.autoSelectFastest = it.toBoolean() }

            // 解码方式留到主线程处理（要重建播放器）
            p.optString("decoderMode").takeIf { it in DECODER_MODES }?.let { decoderMode = it }

            p.optString("rememberGroup").takeIf { it.isNotEmpty() }?.let {
                prefs.edit().putBoolean("remember_group", it.toBoolean()).apply()
            }
            p.optString("lastGroup").takeIf { it.isNotEmpty() }?.let {
                prefs.edit().putString("last_group", it).apply()
            }
        }

        // 分组折叠 / 上次频道（旧备份没有时保持现状）
        json.optJSONArray("collapsedGroups")?.let { arr ->
            val collapsed = mutableSetOf<String>()
            for (i in 0 until arr.length()) collapsed.add(arr.getString(i))
            repository.saveCollapsedGroups(collapsed)
        }
        json.optString("lastChannelId").takeIf { it.isNotEmpty() }?.let {
            repository.lastChannelId = it
        }

        // 隐藏分组 / 隐藏频道 / 自定义排序 / 节目收藏
        json.optJSONArray("hiddenGroups")?.let { arr ->
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) set.add(arr.getString(i))
            repository.hiddenGroups = set
        }
        json.optJSONArray("hiddenChannels")?.let { arr ->
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) set.add(arr.getString(i))
            repository.hiddenChannels = set
        }
        json.optJSONArray("channelOrder")?.let { arr ->
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) list.add(arr.getString(i))
            repository.channelOrder = list
        }
        json.optJSONArray("groupOrder")?.let { arr ->
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) list.add(arr.getString(i))
            repository.groupOrder = list
        }
        json.optString("programFavorites").takeIf { it.isNotEmpty() }?.let {
            repository.programFavorites = it
        }

        return Restored(favs, decoderMode)
    }

    companion object {
        /** 备份文件标识：新版写 qimu-iptv，同时兼容旧版 lanxing-tv 备份 */
        const val BACKUP_APP_ID = "qimu-iptv"
        val BACKUP_APP_IDS = setOf(BACKUP_APP_ID, "lanxing-tv")

        private const val PREFS_NAME = "settings"
        private const val KEY_PROXY_ENABLED = "proxy_enabled"
        private const val KEY_PROXY_MODE = "proxy_mode"
        private const val KEY_PROXY_CUSTOM = "proxy_custom"

        val DECODER_MODES = listOf("auto", "hardware", "software")
    }
}