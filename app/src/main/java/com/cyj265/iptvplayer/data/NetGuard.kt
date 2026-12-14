package com.cyj265.iptvplayer.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 网络可用性守卫。
 *
 * 换台 / 换线路前先确认本机确实能上网，避免在断网状态下把播放器打到
 * 超时换源 / 自动故障转移，最后黑屏几分钟还找不到原因。
 *
 * 判定方式（任一成功即视为可上网）：
 * 1. ConnectivityManager 有激活网络；
 * 2. TCP 连接公共 DNS（223.5.5.5:53 / 114.114.114.114:53）握手成功——
 *    老盒子上 ICMP ping 常被内核策略拦掉，TCP 更接近播放时的真实链路。
 *
 * 后台每 4 秒预热一次结果，切换时直接读缓存，不阻塞遥控器操作。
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

    /** 读缓存（不阻塞）：超过 8 秒未更新时后台补一次，立即返回上次结果 */
    fun isReachable(context: Context): Boolean {
        if (System.currentTimeMillis() - lastCheckedAt > 8_000L) {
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

    /** 立即检测一次（会阻塞当前线程，最多约 2 秒，务必不要在 UI 线程直接调用） */
    fun checkNow(context: Context): Boolean {
        val ok = hasActiveNetwork(context) && tryTcpProbe()
        lastReachable = ok
        lastCheckedAt = System.currentTimeMillis()
        return ok
    }

    /** 后台预热：每 4 秒刷新一次，供 UI 线程零等待读取 */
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
                    Thread.sleep(4_000L)
                } catch (ignored: InterruptedException) {
                    return@Thread
                }
            }
        }, "NetGuard").apply { isDaemon = true }.start()
    }

    private fun hasActiveNetwork(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                val net = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(net) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (e: Throwable) {
            true
        }
    }

    private fun tryTcpProbe(): Boolean {
        for (host in probeHosts) {
            for (port in probePorts) {
                try {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(host, port), 900)
                        return true
                    }
                } catch (ignored: Throwable) {
                }
            }
        }
        return false
    }
}
