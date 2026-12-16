package com.cyj265.iptvplayer.ui

import android.view.View
import android.view.ViewGroup

/**
 * 遥控器焦点导航工具。
 *
 * 电视端设置面板是「左侧导航 + 右侧分区」的双列结构，系统 FocusFinder 常常
 * 跨区跳（从右侧详情直接跳到左侧导航、或跳到被隐藏的按钮），需要自己按屏幕
 * 坐标判断邻居。这些纯 View 计算从 MainActivity 抽出来，Activity 不再背这套逻辑。
 */
object FocusNav {

    /** 该 View 及其子树里是否有焦点 */
    fun containsFocus(root: View): Boolean {
        if (root.hasFocus()) return true
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                if (containsFocus(root.getChildAt(i))) return true
            }
        }
        return false
    }

    /** 分区内按屏幕位置（先上下、再左右）排序的可聚焦控件 */
    fun orderedFocusables(section: View): List<View> {
        val out = ArrayList<View>()
        collectFocusables(section, out)
        if (out.size <= 1) return out
        val loc = Array(out.size) { IntArray(2) }
        out.forEachIndexed { i, v -> v.getLocationOnScreen(loc[i]) }
        return out.withIndex()
            .sortedWith(compareBy({ loc[it.index][1] }, { loc[it.index][0] }))
            .map { it.value }
    }

    private fun collectFocusables(v: View, out: MutableList<View>) {
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) collectFocusables(v.getChildAt(i), out)
        } else if (v.isShown && v.isFocusable && v.isEnabled) {
            out.add(v)
        }
    }

    /**
     * 在同一个分区内、指定方向上是否还有别的可聚焦控件。
     * 用来拦住 FocusFinder 把焦点甩到分区外（例如从详情区跳到左侧导航）。
     *
     * @param overlapRatio 判定「同一行/同一列」所需的重叠比例，默认 1/3，太小会把斜向邻居也算进来
     */
    fun hasNeighbor(
        section: View,
        focused: View,
        horizontal: Boolean,
        forward: Boolean,
        overlapRatio: Int = 3
    ): Boolean {
        if (!containsFocus(section)) return false
        val fLoc = IntArray(2)
        focused.getLocationOnScreen(fLoc)
        val fW = focused.width
        val fH = focused.height
        for (v in orderedFocusables(section)) {
            if (v === focused) continue
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            if (horizontal) {
                val overlapY = minOf(fLoc[1] + fH, loc[1] + v.height) - maxOf(fLoc[1], loc[1])
                if (overlapY <= fH / overlapRatio) continue
                if (forward && loc[0] > fLoc[0]) return true
                if (!forward && loc[0] < fLoc[0]) return true
            } else {
                val overlapX = minOf(fLoc[0] + fW, loc[0] + v.width) - maxOf(fLoc[0], loc[0])
                if (overlapX <= fW / overlapRatio) continue
                if (forward && loc[1] > fLoc[1]) return true
                if (!forward && loc[1] < fLoc[1]) return true
            }
        }
        return false
    }

    /** 深度优先找第一个可聚焦子 View（跳过 GONE / 禁用控件，避免定位到被隐藏的按钮） */
    fun firstFocusableChild(parent: View): View? {
        if (parent is ViewGroup) {
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                if (!child.isShown || !child.isEnabled) continue
                if (child.isFocusable) return child
                val sub = firstFocusableChild(child)
                if (sub != null) return sub
            }
        }
        return null
    }
}