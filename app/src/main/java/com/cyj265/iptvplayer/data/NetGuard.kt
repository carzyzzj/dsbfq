package com.cyj265.iptvplayer.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 网络可用性守卫。
 *
 * 换台 / 换线路前先确认本机确实能上网，避免在断网状态下把播放器打到
 * 超时换源 / 自动故障转移，最后黑屏几分钟还找不到原因。
 *
 * 判定方式：
 * 1. 没有活动网络 → 不可用；
 * 2. 有网络且系统标记 VALIDATED（已通过系统连通性校验）→ 直接判可用，不再发探测包；
 * 3. 有网络但未 VALIDATED（定制 ROM / 老盒子常见）→ TCP 连接公共 DNS 的 53/443/80
 *    任一成功即视为可上网——老盒子上 ICMP ping 常被内核策略拦掉，TCP 更接近播放时的真实链路。
 *
 * 后台每 15 秒预热一次结果，切换时直接读缓存，不阻塞遥控器操作。
 */
object NetGuard {

    /** 最近一次检测结果（默认乐观：未检测过视为可用，避免启动即挡操作） */
    @Volatile
    private var lastReachable = true

    @Volatile
    private var lastCheckedAt = 0L

    @Volatile
    private var started = false

    private val probeHosts = arrayOf("223.5.5.5", "114.114.114.114", "119.29.29.29")
    /**
     * 探测端口：53 / 443 / 80 依次尝试。
     * 部分路由器或运营商封了 TCP 53，只测 53 会误判成「断网」，
     * 结果明明能上网却被拦住不让换台，这里补上 443/80 兜底。
     */
    private val probePorts = intArrayOf(53, 443, 80)

    /** 读缓存（不阻塞）：超过 20 秒未更新时后台补一次，立即返回上次结果 */
    fun isReachable(context: Context): Boolean {
        if (System.currentTimeMillis() - lastCheckedAt > 20_000L) {
            refreshAsync(context)
        }
        return lastReachable
    }

    @Volatile
    private var refreshing = false

    /** 异步刷新一次（去重，不阻塞调用线程） */
    fun refreshAsync(context: Context) {
        if (refreshing) return
        refreshing = true
        val app = context.applicationContext
        Thread({
            try {
                checkNow(app)
            } catch (ignored: Throwable) {
            } finally {
                refreshing = false
            }
        }, "NetGuard-refresh").apply { isDaemon = true }.start()
    }

    /** 立即检测一次（会阻塞当前线程，最多约 5 秒，务必不要在 UI 线程直接调用） */
    fun checkNow(context: Context): Boolean {
        val ok = when (networkState(context)) {
            STATE_VALIDATED -> true                  // 系统已确认 Internet 可用，直接用结论，不再发探测包
            STATE_CONNECTED -> tryTcpProbe()         // 连上了但系统还没验证（老盒子/定制 ROM 常见）：TCP 探测兜底
            else -> false                            // 没有活动网络
        }
        lastReachable = ok
        lastCheckedAt = System.currentTimeMillis()
        return ok
    }

    /** 后台预热：每 15 秒刷新一次，供 UI 线程零等待读取（旧版 4 秒一轮，唤醒过于频繁） */
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        Thread({
            while (true) {
                try {
                    checkNow(app)
                } catch (ignored: Throwable) {
                }
                try {
                    Thread.sleep(15_000L)
                } catch (ignored: InterruptedException) {
                    return@Thread
                }
            }
        }, "NetGuard").apply { isDaemon = true }.start()
    }

    private const val STATE_NONE = 0
    private const val STATE_CONNECTED = 1
    private const val STATE_VALIDATED = 2

    /**
     * 1) 无活动网络 → NONE；
     * 2) 有 INTERNET 且 VALIDATED → VALIDATED（可上网的权威结论）；
     * 3) 有 INTERNET 但未 VALIDATED → CONNECTED，需要探测进一步判断。
     */
    private fun networkState(context: Context): Int {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return STATE_CONNECTED
            val net = cm.activeNetwork ?: return STATE_NONE
            val caps = cm.getNetworkCapabilities(net) ?: return STATE_NONE
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return STATE_NONE
            if (Build.VERSION.SDK_INT >= 23 && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                STATE_VALIDATED
            } else {
                STATE_CONNECTED
            }
        } catch (e: Throwable) {
            STATE_CONNECTED
        }
    }

    private fun tryTcpProbe(): Boolean {
        for (host in probeHosts) {
            for (port in probePorts) {
                try {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(host, port), 600)
                        return true
                    }
                } catch (ignored: Throwable) {
                }
            }
        }
        return false
    }
}
