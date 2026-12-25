package com.videoplayer.local

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * 包住视频列表的容器：检测到「水平滑动」时拦截事件并回调 [onSwipe]（true=向左滑，切到下一页），
 * 垂直滚动仍交给 RecyclerView 处理；横向滑动被拦截后不会误触发条目点击。
 */
class SwipeInterceptLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    /** true = 向左滑（下一页），false = 向右滑（上一页）。 */
    var onSwipe: ((Boolean) -> Unit)? = null

    /** 返回 true 表示这次触摸不参与滑动切页（例如落在可横向滚动的标签栏 / 输入框上）。 */
    var interceptBlocked: ((Float, Float) -> Boolean)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val swipeDistance = 64f * context.resources.displayMetrics.density

    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    private var blocked = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                swiping = false
                blocked = interceptBlocked?.invoke(ev.x, ev.y) ?: false
            }
            MotionEvent.ACTION_MOVE -> {
                if (blocked) return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (!swiping && abs(dx) > touchSlop * 2 && abs(dx) > abs(dy) * 1.4f) {
                    swiping = true
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                swiping = false
                blocked = false
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_UP -> {
                if (swiping) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > swipeDistance && abs(dx) > abs(dy)) {
                        onSwipe?.invoke(dx < 0)
                    }
                }
                swiping = false
            }
            MotionEvent.ACTION_CANCEL -> swiping = false
        }
        return true
    }
}
