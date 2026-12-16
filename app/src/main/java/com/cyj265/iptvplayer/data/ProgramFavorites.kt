package com.cyj265.iptvplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 节目收藏（把某个频道的某档节目记下来，之后一键回到该频道）。
 *
 * 持久化格式存在 PlaylistRepository.programFavorites 里（一段 JSON 字符串），
 * 这里只负责 JSON ↔ 列表的转换，从 MainActivity 抽出来便于复用和测试。
 */
data class ProgramFav(
    val channelId: String,
    val channelName: String,
    val title: String,
    val start: Long
)

object ProgramFavorites {

    /** 解析保存的收藏；内容为空或损坏时返回空列表，绝不抛异常 */
    fun parse(json: String): MutableList<ProgramFav> {
        val out = ArrayList<ProgramFav>()
        if (json.isBlank()) return out
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("channelId", "")
                if (id.isEmpty()) continue
                out.add(
                    ProgramFav(
                        channelId = id,
                        channelName = o.optString("channelName", ""),
                        title = o.optString("title", ""),
                        start = o.optLong("start", 0L)
                    )
                )
            }
        } catch (ignored: Throwable) {
        }
        return out
    }

    /** 序列化为紧凑 JSON 字符串；失败时返回空串（调用方据此跳过保存） */
    fun toJson(list: List<ProgramFav>): String {
        return try {
            val arr = JSONArray()
            for (f in list) {
                val o = JSONObject()
                o.put("channelId", f.channelId)
                o.put("channelName", f.channelName)
                o.put("title", f.title)
                o.put("start", f.start)
                arr.put(o)
            }
            arr.toString()
        } catch (ignored: Throwable) {
            ""
        }
    }
}