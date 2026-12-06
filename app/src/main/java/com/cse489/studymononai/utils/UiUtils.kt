package com.cse489.studymononai.utils

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

object UiUtils {

    /**
     * Prevents headers and top toolbars from colliding with the system status bar
     * on Android 15+ (edge-to-edge mode).
     */
    fun applyTopSystemBarInset(view: View, extraTopDp: Int = 16) {
        val initialLeft = view.paddingLeft
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom
        val extraPx = (extraTopDp * view.resources.displayMetrics.density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val topBar = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(initialLeft, topBar + extraPx, initialRight, initialBottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    /**
     * Applies both top status bar and bottom gesture bar insets to full-screen activities.
     */
    fun applyFullSystemBarInsets(view: View, extraHorizontalDp: Int = 20, extraVerticalDp: Int = 16) {
        val density = view.resources.displayMetrics.density
        val hPx = (extraHorizontalDp * density).toInt()
        val vPx = (extraVerticalDp * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(hPx, bars.top + vPx, hPx, bars.bottom + vPx)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}