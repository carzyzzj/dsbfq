package com.cyj265.iptvplayer.data

import android.content.Context
import android.content.SharedPreferences

/**
 * GitHub 加速代理（全局）。
 *
 * 设置里的「代理功能开关」开启后，所有 GitHub 域名的链接（仓库页 / API /
 * raw.githubusercontent / gist / releases 资源）统一加代理前缀：
 *   https://gh-proxy.org/ 、https://v4.gh-proxy.org/ 或用户自定义前缀。
 *
 * 非 GitHub 域名（直播源、EPG、台标 CDN 等）一律原样返回，避免误伤。
 * 代理服务返回 302 时由调用方自行跟随（HttpLoader 已支持）。
 */
object GithubProxy {

    @Volatile
    private var appContext: Context? = null

    private const val PREFS = "settings"

    /** 命中即视为 GitHub 资源的域名后缀 */
    private val GITHUB_HOST_SUFFIXES = listOf(
        "github.com",
        "githubusercontent.com",
        "githubassets.com"
    )

    const val MODE_GH_PROXY = "gh-proxy.org"
    const val MODE_V4_GH_PROXY = "v4.gh-proxy.org"
    const val MODE_CUSTOM = "custom"

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(): SharedPreferences? =
        try {
            appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        } catch (e: Throwable) {
            null
        }

    fun isEnabled(): Boolean = prefs()?.getBoolean("proxy_enabled", false) ?: false

    fun mode(): String = prefs()?.getString("proxy_mode", MODE_GH_PROXY) ?: MODE_GH_PROXY

    fun customUrl(): String = prefs()?.getString("proxy_custom", "") ?: ""

    /** 归一化：去空格、补结尾斜杠 */
    fun normalizePrefix(url: String): String {
        val t = url.trim()
        if (t.isEmpty()) return ""
        return if (t.endsWith("/")) t else "$t/"
    }

    /** 当前生效前缀；未开启代理 / 自定义为空时返回 null */
    fun currentPrefix(): String? {
        if (!isEnabled()) return null
        val prefix = when (mode()) {
            MODE_V4_GH_PROXY -> "https://v4.gh-proxy.org/"
            MODE_CUSTOM -> normalizePrefix(customUrl())
            else -> "https://gh-proxy.org/"
        }
        return prefix.ifBlank { null }
    }

    /** 是否为 GitHub 系链接 */
    fun isGithubUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val host = try {
            java.net.URL(url).host?.lowercase() ?: return false
        } catch (e: Throwable) {
            // 非标准 URL（如 P2P 地址）：退化成字符串判断
            val lower = url.lowercase()
            return GITHUB_HOST_SUFFIXES.any { lower.contains("://$it/") || lower.contains("://$it:") }
        }
        return GITHUB_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
    }

    /**
     * 给 GitHub 链接套代理前缀；已套过（自身就是代理域名）或非 GitHub 链接原样返回。
     */
    fun wrap(url: String): String {
        if (url.isBlank()) return url
        val prefix = currentPrefix() ?: return url
        val lower = url.lowercase()
        // 已经是代理链接：不重复套
        if (lower.startsWith("https://gh-proxy.org/") ||
            lower.startsWith("https://v4.gh-proxy.org/") ||
            lower.startsWith(prefix.lowercase())
        ) return url
        if (!isGithubUrl(url)) return url
        return prefix + url
    }
}
