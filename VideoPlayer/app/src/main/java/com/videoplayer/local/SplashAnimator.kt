package com.videoplayer.local

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.WindowManager
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.sin

/**
 * 启动动画「一镜到底」：
 * 一个 ValueAnimator 单时间轴从 0 跑到总时长，每一帧由 [render] 统一算出所有属性的值
 * （白帧 → 种子从 1px 长出 → 放大铺满 → 停留 → 弧线飞到标题左侧 → 白底/内容淡入 →
 * 竖线点动成线 → 滑到文字右侧 → 停一拍 → 折返逐字揭示标题 → 竖线收点淡出），
 * 没有阶段间的回调接力，所以不会出现卡顿/断帧。
 */
class SplashAnimator(
    private val activity: MainActivity,
    private val overlay: View,
    private val bg: View,
    private val big: ImageView,
    private val content: View,
    private val headerIcon: ImageView,
    private val titleText: TextView,
    private val cursor: View,
    private val onReady: () -> Unit,
    private val onFinished: () -> Unit
) {

    private var animator: ValueAnimator? = null
    private var flight: FloatArray? = null
    private var charLefts: FloatArray? = null
    private var rightEnd = 0f
    private var textLength = 0

    fun start() {
        val size = splashIconSize(currentWindowSize(activity)[0], currentWindowSize(activity)[1])
        val lp = big.layoutParams
        lp.width = size
        lp.height = size
        big.layoutParams = lp
        big.translationX = 0f
        big.translationY = 0f
        big.scaleX = 1f / size
        big.scaleY = 1f / size
        big.alpha = 0f
        cursor.visibility = View.GONE
        titleText.alpha = 0f
        content.alpha = 0f
        bg.alpha = 1f
        overlay.visibility = View.VISIBLE
        textLength = titleText.text?.toString().orEmpty().length
        // 动画期间给参与变化的 View 上硬件层：放大/位移交给 GPU 合成，高刷下不掉帧
        listOf(overlay, bg, big, content, titleText, cursor).forEach {
            it.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }

        overlay.doOnLayoutCompat {
            onReady()
            val total = SplashTiming.totalMs(textLength)
            val anim = ValueAnimator.ofFloat(0f, total.toFloat())
            anim.duration = total
            anim.interpolator = LinearInterpolator()
            anim.addUpdateListener { render((it.animatedValue as Float).toLong()) }
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (activity.isFinishing || activity.isDestroyed) return
                    finish()
                }
            })
            animator = anim
            anim.start()
        }
    }

    fun cancel() {
        animator?.cancel()
        animator = null
    }

    private fun finish() {
        overlay.visibility = View.GONE
        titleText.alpha = 1f
        titleText.clipBounds = null
        cursor.visibility = View.GONE
        cursor.alpha = 1f
        cursor.scaleY = 1f
        cursor.translationX = 0f
        headerIcon.alpha = 1f
        content.alpha = 1f
        listOf(overlay, bg, big, content, titleText, cursor).forEach {
            it.setLayerType(View.LAYER_TYPE_NONE, null)
        }
        onFinished()
    }

    /** 单时间轴渲染：给定当前毫秒 t，算出每一帧所有元素的姿态。 */
    private fun render(t: Long) {
        val bigSize = big.width.coerceAtLeast(1)
        val seedScale = dp(SplashTiming.SEED_DP).toFloat() / bigSize

        when {
            t < SplashTiming.SEED_START -> {
                big.alpha = 0f
            }
            t < SplashTiming.FILL_START -> {
                val f = ease(SplashTiming.standardEasing, t, SplashTiming.SEED_START, SplashTiming.SEED_GROW)
                big.alpha = f
                val s = (1f / bigSize) + (seedScale - 1f / bigSize) * f
                big.scaleX = s
                big.scaleY = s
            }
            t < SplashTiming.HOLD_START -> {
                val f = ease(SplashTiming.enterEasing, t, SplashTiming.FILL_START, SplashTiming.FILL_GROW)
                big.alpha = 1f
                val s = seedScale + (1f - seedScale) * f
                big.scaleX = s
                big.scaleY = s
            }
            t < SplashTiming.FLY_START -> {
                big.alpha = 1f
                big.scaleX = 1f
                big.scaleY = 1f
            }
            t < SplashTiming.CURSOR_START -> {
                if (flight == null) flight = measureIconFlight(big, headerIcon)
                val f = ease(SplashTiming.standardEasing, t, SplashTiming.FLY_START, SplashTiming.FLY)
                val fl = flight!!
                big.translationX = fl[0] * f
                big.translationY = fl[1] * f - dp(SplashTiming.FLY_ARC_DP) * sin(PI.toFloat() * f)
                val sc = 1f + (fl[2] - 1f) * f
                big.scaleX = sc
                big.scaleY = sc
            }
            else -> {
                if (big.visibility != View.GONE) {
                    big.visibility = View.GONE
                    headerIcon.alpha = 1f
                }
            }
        }

        // 白底 / 主内容错峰淡入淡出
        val fadeF = ease(SplashTiming.standardEasing, t, SplashTiming.FADE_START, SplashTiming.FADE)
        bg.alpha = 1f - fadeF
        content.alpha = fadeF

        // 标题揭示：竖线点→线→右移→停一拍→折返逐字显现→收点淡出
        if (t >= SplashTiming.CURSOR_START) {
            if (charLefts == null) prepareTitle()
            val cl = charLefts ?: return
            if (cursor.visibility != View.VISIBLE) {
                cursor.visibility = View.VISIBLE
                cursor.alpha = 1f
                cursor.translationX = 0f
                cursor.scaleY = 0.08f
                titleText.alpha = 1f
                titleText.clipBounds = Rect(titleText.width, 0, titleText.width, titleText.height)
            }
            val sweepDur = SplashTiming.REVEAL_BASE + SplashTiming.REVEAL_PER_CHAR * textLength
            val sweepEnd = SplashTiming.SWEEP_START + sweepDur
            when {
                t < SplashTiming.SLIDE_START -> {
                    val f = ease(SplashTiming.enterEasing, t, SplashTiming.CURSOR_START, SplashTiming.CURSOR_GROW)
                    cursor.scaleY = 0.08f + 0.92f * f
                }
                t < SplashTiming.SLIDE_END -> {
                    val f = ease(SplashTiming.standardEasing, t, SplashTiming.SLIDE_START, SplashTiming.CURSOR_SLIDE)
                    cursor.scaleY = 1f
                    cursor.translationX = rightEnd * f
                }
                t < SplashTiming.SWEEP_START -> {
                    cursor.translationX = rightEnd
                }
                t < sweepEnd -> {
                    val f = ((t - SplashTiming.SWEEP_START).toFloat() / sweepDur).coerceIn(0f, 1f)
                    cursor.translationX = rightEnd * (1f - f)
                    val revealed = (f * textLength).toInt().coerceIn(0, textLength)
                    val clipLeft = if (revealed == 0) {
                        titleText.width
                    } else {
                        cl[textLength - revealed].toInt()
                    }
                    titleText.clipBounds = Rect(clipLeft, 0, titleText.width, titleText.height)
                }
                else -> {
                    titleText.clipBounds = null
                    val f = ease(SplashTiming.exitEasing, t, sweepEnd, SplashTiming.CURSOR_SHRINK)
                    cursor.scaleY = 1f - 0.92f * f
                    cursor.alpha = 1f - f
                }
            }
        }
    }

    private fun prepareTitle() {
        val text = titleText.text?.toString().orEmpty()
        val layout = titleText.layout ?: return
        val len = text.length
        val arr = FloatArray(len + 1)
        for (i in 0 until len) {
            arr[i] = layout.getPrimaryHorizontal(i)
        }
        arr[len] = layout.getLineRight(0).coerceAtLeast(1f)
        charLefts = arr
        rightEnd = arr[len] + dp(CURSOR_END_MARGIN_DP)
    }

    // ---------- 几何计算（统一入口，适配任意屏幕比例） ----------

    private fun currentWindowSize(activity: MainActivity): IntArray {
        return if (Build.VERSION.SDK_INT >= 30) {
            val bounds = activity.windowManager.currentWindowMetrics.bounds
            intArrayOf(bounds.width(), bounds.height())
        } else {
            val metrics = activity.resources.displayMetrics
            intArrayOf(metrics.widthPixels, metrics.heightPixels)
        }
    }

    private fun splashIconSize(windowWidth: Int, windowHeight: Int): Int {
        val margin = dp(SplashTiming.MARGIN_DP)
        return (minOf(windowWidth, windowHeight) - margin * 2).coerceAtLeast(dp(120))
    }

    private fun viewCenterInWindow(view: View): FloatArray {
        val location = IntArray(2)
        view.getLocationInWindow(location)
        return floatArrayOf(location[0] + view.width / 2f, location[1] + view.height / 2f)
    }

    private fun measureIconFlight(source: View, target: View): FloatArray {
        val sourceCenter = viewCenterInWindow(source)
        val targetCenter = viewCenterInWindow(target)
        val scale = if (source.width > 0) target.width.toFloat() / source.width else 1f
        return floatArrayOf(
            targetCenter[0] - sourceCenter[0],
            targetCenter[1] - sourceCenter[1],
            scale
        )
    }

    private fun ease(interpolator: Interpolator, t: Long, start: Long, duration: Long): Float {
        if (duration <= 0L) return if (t >= start) 1f else 0f
        return interpolator.getInterpolation(((t - start).toFloat() / duration).coerceIn(0f, 1f))
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    /** doOnLayout 的轻量实现，避免在非 androidx 环境里多引依赖。 */
    private fun View.doOnLayoutCompat(action: () -> Unit) {
        if (width > 0) {
            action()
        } else {
            addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    v.removeOnLayoutChangeListener(this)
                    action()
                }
            })
        }
    }
}

/** 启动动画单时间轴的阶段时长与缓动（统一入口）。 */
private object SplashTiming {
    const val WHITE_HOLD = 380L
    const val SEED_GROW = 380L
    const val FILL_GROW = 520L
    const val BIG_HOLD = 1100L
    const val FLY = 560L
    const val FADE_DELAY = 140L
    const val FADE = 420L
    const val CURSOR_GROW = 240L
    const val CURSOR_SLIDE = 360L
    const val CURSOR_BEAT = 100L
    const val REVEAL_PER_CHAR = 120L
    const val REVEAL_BASE = 90L
    const val CURSOR_SHRINK = 280L
    const val SEED_DP = 44
    const val FLY_ARC_DP = 28
    const val MARGIN_DP = 24

    const val SEED_START = WHITE_HOLD
    const val FILL_START = SEED_START + SEED_GROW
    const val HOLD_START = FILL_START + FILL_GROW
    const val FLY_START = HOLD_START + BIG_HOLD
    const val FADE_START = FLY_START + FADE_DELAY
    const val CURSOR_START = FLY_START + FLY
    const val SLIDE_START = CURSOR_START + CURSOR_GROW
    const val SLIDE_END = SLIDE_START + CURSOR_SLIDE
    const val SWEEP_START = SLIDE_END + CURSOR_BEAT

    fun totalMs(chars: Int): Long =
        SWEEP_START + REVEAL_BASE + REVEAL_PER_CHAR * chars + CURSOR_SHRINK

    val enterEasing: Interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    val standardEasing: Interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
    val exitEasing: Interpolator = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
}

private const val CURSOR_END_MARGIN_DP = 5
