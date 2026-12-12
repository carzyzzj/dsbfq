package com.cyj265.iptvplayer

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat

/**
 * 开机自启动接收器：
 * 监听 BOOT_COMPLETED（以及部分盒子 ROM 使用的 QUICKBOOT_POWERON）广播，
 * 用户开启"开机自启动"后，盒子开机自动启动栖木IPTV并接着播上次的频道。
 *
 * 老盒子开机广播往往早于 Launcher/网络就绪，一次 startActivity 容易被打断，
 * 所以这里做多次重试（3s / 8s / 15s）；Android 10+ 起系统禁止后台进程直接拉起
 * Activity，BOOT_COMPLETED 不在豁免范围，直接 startActivity 会被静默拦截，
 * 因此在 Q 及以上额外发一条通知兜底，用户按 OK 即可打开。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        // 读取用户设置：是否开启开机自启（默认开启，电视盒子场景）
        val prefs = context.getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_boot", true)) return

        val appContext = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        var notified = false

        // 多次重试：盒子刚开机时 Launcher 可能还没起来，第一次 startActivity 会被吞掉
        LAUNCH_DELAYS_MS.forEach { delayMs ->
            handler.postDelayed({
                try {
                    val launchIntent = appContext.packageManager
                        .getLaunchIntentForPackage(appContext.packageName) ?: return@postDelayed
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !notified) {
                        notified = true
                        postLaunchNotification(appContext, launchIntent)
                    }
                    appContext.startActivity(launchIntent)
                } catch (ignored: Throwable) {
                    // startActivity 被系统拦截时通知已在前面发出，无需额外处理
                }
            }, delayMs)
        }
    }

    /** Android 10+ 的后台启动兜底：发通知，用户按 OK 打开应用。 */
    private fun postLaunchNotification(context: Context, launchIntent: Intent) {
        try {
            // Android 13+ 需要通知权限；未授权时只能靠上面的直接启动
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID, "开机启动", NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "开机后提醒打开栖木IPTV" }
                nm.createNotificationChannel(channel)
            }
            val pi = PendingIntent.getActivity(
                context, 0, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_play)
                .setContentTitle("栖木IPTV 已就绪")
                .setContentText("按 OK 打开继续观看")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(NOTIFICATION_ID, notification)
        } catch (ignored: Throwable) {
        }
    }

    companion object {
        const val CHANNEL_ID = "boot_launch"
        const val NOTIFICATION_ID = 1001

        /** 3 秒等系统初始化，之后两次重试覆盖启动慢的老盒子 */
        private val LAUNCH_DELAYS_MS = longArrayOf(3000L, 8000L, 15000L)

        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            // 部分盒子/魔改 ROM 的开机完成广播
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
