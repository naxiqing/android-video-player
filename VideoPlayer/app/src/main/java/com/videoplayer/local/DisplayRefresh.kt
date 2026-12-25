package com.videoplayer.local

import android.app.Activity
import android.os.Build

/** 把窗口锁到系统允许的最高刷新率（在与当前分辨率一致的模式里挑刷新率最高的）。 */
object DisplayRefresh {

    fun lockToMaxRefreshRate(activity: Activity) {
        if (Build.VERSION.SDK_INT < 23) return
        try {
            @Suppress("DEPRECATION")
            val display = activity.windowManager.defaultDisplay
            val current = display.mode
            val modes = display.supportedModes
            if (modes == null || modes.isEmpty()) return
            // 优先同分辨率下刷新率最高的模式，避免切分辨率带来的重排闪烁
            val sameResolution = modes.filter {
                it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
            }
            val candidates = if (sameResolution.isNotEmpty()) sameResolution else modes.toList()
            val best = candidates.maxByOrNull { it.refreshRate } ?: return
            if (best.modeId == current.modeId) return
            val lp = activity.window.attributes
            lp.preferredDisplayModeId = best.modeId
            lp.preferredRefreshRate = best.refreshRate
            activity.window.attributes = lp
        } catch (_: Throwable) {
            // 个别机型/窗口不可用时忽略，保持系统默认刷新率
        }
    }
}
