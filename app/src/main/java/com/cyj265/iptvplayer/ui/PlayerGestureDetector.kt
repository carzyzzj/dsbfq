package com.cyj265.iptvplayer.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 触屏播放区手势识别。
 *
 * 不用 GestureDetector：它在部分国产 ROM / TV-Input 上会把事件吃掉，导致手势全部失效。
 * 这里直接用 [View.OnTouchListener] 自己算位移与时长，并且**必须返回 true** 消费事件，
 * 否则父容器（外层 FrameLayout / ScrollView）会抢走后续事件。
 *
 * 手势约定：
 *  - 上滑 → 下一个频道，下滑 → 上一个频道
 *  - 左滑 → 下一条线路，右滑 → 上一条线路
 *  - 单击 → 呼出 / 收起频道列表
 *  - 长按 → 呼出 / 收起设置
 */
class PlayerGestureDetector(
    context: Context,
    private val onChannelStep: (delta: Int) -> Unit,
    private val onLineStep: (next: Boolean) -> Unit,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit
) : View.OnTouchListener {

    private val swipeSlop = context.resources.displayMetrics.density * 60f   // 超过 60dp 才算滑动
    private val tapSlop = context.resources.displayMetrics.density * 24f     // 位移小于 24dp 才算点击
    private val handler = Handler(Looper.getMainLooper())

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var moved = false
    private var longPressFired = false

    private val longPressRunnable = Runnable {
        if (!moved) {
            longPressFired = true
            onLongPress()
        }
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downAt = System.currentTimeMillis()
                moved = false
                longPressFired = false
                handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!moved) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (hypot(dx, dy) > tapSlop) {
                        moved = true
                        handler.removeCallbacks(longPressRunnable)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                if (longPressFired) {
                    longPressFired = false
                    return true
                }
                val dx = event.x - downX
                val dy = event.y - downY
                val elapsed = System.currentTimeMillis() - downAt
                val absDx = abs(dx)
                val absDy = abs(dy)
                when {
                    absDx > swipeSlop || absDy > swipeSlop -> {
                        if (absDx > absDy) {
                            // 左滑 = 下一条线路，右滑 = 上一条线路
                            onLineStep(dx < 0)
                        } else {
                            // 上滑 = 下一个频道，下滑 = 上一个频道
                            onChannelStep(if (dy < 0) 1 else -1)
                        }
                    }
                    elapsed < TAP_MAX_MS && !moved -> onTap()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                return true
            }

            else -> return true
        }
    }

    /** Activity 销毁时调用，避免 Runnable 泄漏 */
    fun release() {
        handler.removeCallbacks(longPressRunnable)
    }

    private companion object {
        const val LONG_PRESS_MS = 500L
        const val TAP_MAX_MS = 700L
    }
}
