package com.tdpham.navitvbrowser.ui

import android.annotation.SuppressLint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

object FocusAnimationHelper {

    private const val FOCUSED_SCALE = 1.07f
    private const val PRESSED_SCALE = 0.95f
    private const val ANIM_DURATION_IN_MS = 170L
    private const val ANIM_DURATION_OUT_MS = 125L
    private val overshootInterpolator = OvershootInterpolator(1.25f)
    private val decelerateInterpolator = DecelerateInterpolator(1.4f)

    @SuppressLint("ClickableViewAccessibility")
    fun apply(
        view: View,
        focusedScale: Float = FOCUSED_SCALE,
        onFocusChange: ((View, Boolean) -> Unit)? = null
    ) {
        val density = view.resources.displayMetrics.density
        val focusedElevationPx = 6f * density
        val focusedTranslationZPx = 4f * density

        view.setOnFocusChangeListener { v, hasFocus ->
            val targetScale = if (hasFocus) focusedScale else 1f
            val targetZ = if (hasFocus) focusedTranslationZPx else 0f

            v.elevation = if (hasFocus) focusedElevationPx else 0f
            v.animate().cancel()
            v.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .translationZ(targetZ)
                .setInterpolator(if (hasFocus) overshootInterpolator else decelerateInterpolator)
                .setDuration(if (hasFocus) ANIM_DURATION_IN_MS else ANIM_DURATION_OUT_MS)
                .start()

            onFocusChange?.invoke(v, hasFocus)
        }

        view.setOnKeyListener { v, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            ) {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            v.animate().scaleX(PRESSED_SCALE).scaleY(PRESSED_SCALE).setDuration(70L).start()
                        }
                    }
                    KeyEvent.ACTION_UP -> {
                        val restScale = if (v.hasFocus()) focusedScale else 1f
                        v.animate()
                            .scaleX(restScale)
                            .scaleY(restScale)
                            .setInterpolator(overshootInterpolator)
                            .setDuration(130L)
                            .start()
                    }
                }
            }
            false
        }

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(PRESSED_SCALE).scaleY(PRESSED_SCALE).setDuration(65L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val restScale = if (v.hasFocus()) focusedScale else 1f
                    v.animate()
                        .scaleX(restScale)
                        .scaleY(restScale)
                        .setInterpolator(overshootInterpolator)
                        .setDuration(120L)
                        .start()
                }
            }
            false
        }
    }

    fun applyAll(vararg views: View) {
        views.forEach { apply(it) }
    }

    fun animateEntrance(view: View, index: Int) {
        if (index > 10) return
        val slidePx = 14f * view.resources.displayMetrics.density
        view.alpha = 0f
        view.translationY = slidePx
        view.scaleX = 0.985f
        view.scaleY = 0.985f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(index * 24L)
            .setDuration(220L)
            .setInterpolator(decelerateInterpolator)
            .start()
    }
}
