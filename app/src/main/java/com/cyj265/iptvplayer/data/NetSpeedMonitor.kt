package com.cyj265.iptvplayer.data

import android.net.TrafficStats
import android.os.Process

/**
 * 实时网速采样（每秒一次）。
 *
 * 用 TrafficStats 统计本应用 UID 的累计接收字节差，得到真实的下载速率——
 * 比 ExoPlayer 的码率估算更贴近“当前这一路流到底跑多快”，
 * 也能反映切台/换源时的加载峰值。
 *
 * 设备不支持 TrafficStats（部分老盒子返回 UNSUPPORTED）时返回 0，
 * 调用方可退回码率估算。
 */
class NetSpeedMonitor {

    private var lastRxBytes = -1L
    private var lastSampleAt = 0L
    private var smoothedBps = 0.0

    /** 采样并返回当前下载速率（字节/秒）。 */
    fun sample(): Long {
        val uidRx = try {
            TrafficStats.getUidRxBytes(Process.myUid())
        } catch (e: Throwable) {
            TrafficStats.UNSUPPORTED.toLong()
        }
        val rx = if (uidRx >= 0) uidRx else try {
            TrafficStats.getTotalRxBytes()
        } catch (e: Throwable) {
            TrafficStats.UNSUPPORTED.toLong()
        }
        val now = System.currentTimeMillis()
        if (rx < 0) {
            reset()
            return 0L
        }
        if (lastRxBytes < 0 || lastSampleAt == 0L) {
            lastRxBytes = rx
            lastSampleAt = now
            return 0L
        }
        val elapsed = now - lastSampleAt
        if (elapsed < 300L) return smoothedBps.toLong()
        var delta = rx - lastRxBytes
        if (delta < 0) delta = 0 // 计数器回绕/重置
        val instant = delta * 1000.0 / elapsed
        // 轻度平滑，避免数字每秒乱跳
        smoothedBps = if (smoothedBps <= 0.0) instant else smoothedBps * 0.6 + instant * 0.4
        lastRxBytes = rx
        lastSampleAt = now
        return smoothedBps.toLong()
    }

    fun reset() {
        lastRxBytes = -1L
        lastSampleAt = 0L
        smoothedBps = 0.0
    }

    companion object {
        /** 人类可读速率：B/s → KB/s → MB/s，保留一位小数。 */
        fun format(bytesPerSecond: Long): String {
            if (bytesPerSecond <= 0) return "0 KB/s"
            return when {
                bytesPerSecond < 1024 -> "$bytesPerSecond B/s"
                bytesPerSecond < 1024 * 1024 -> String.format(
                    java.util.Locale.US, "%.0f KB/s", bytesPerSecond / 1024.0
                )
                else -> String.format(
                    java.util.Locale.US, "%.1f MB/s", bytesPerSecond / 1024.0 / 1024.0
                )
            }
        }
    }
}
