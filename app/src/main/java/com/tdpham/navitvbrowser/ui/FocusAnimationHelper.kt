package com.tdpham.navitvbrowser.ui

import android.annotation.SuppressLint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator

object FocusAnimationHelper {

    private const val FOCUSED_SCALE = 1.07f
    private const val PRESSED_SCALE = 0.95f
    private const val ANIM_DURATION_IN_MS = 165L
    private const val ANIM_DURATION_OUT_MS = 125L
    private val overshootInterpolator = OvershootInterpolator(1.18f)
    private val smoothEaseOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)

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
                .setInterpolator(if (hasFocus) overshootInterpolator else smoothEaseOut)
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
                            v.animate().cancel()
                            v.animate()
                                .scaleX(PRESSED_SCALE)
                                .scaleY(PRESSED_SCALE)
                                .setInterpolator(smoothEaseOut)
                                .setDuration(65L)
                                .start()
                        }
                    }
                    KeyEvent.ACTION_UP -> {
                        val restScale = if (v.hasFocus()) focusedScale else 1f
                        v.animate().cancel()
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
                    v.animate().cancel()
                    v.animate()
                        .scaleX(PRESSED_SCALE)
                        .scaleY(PRESSED_SCALE)
                        .setInterpolator(smoothEaseOut)
                        .setDuration(65L)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val restScale = if (v.hasFocus()) focusedScale else 1f
                    v.animate().cancel()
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
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = slidePx
        view.scaleX = 0.985f
        view.scaleY = 0.985f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(index * 22L)
            .setDuration(220L)
            .setInterpolator(smoothEaseOut)
            .start()
    }

    /** Smooth slide-down + fade-in for floating HUD pills (voice, game mode, hints). */
    fun animateFloatingIn(view: View, slideFromTop: Boolean = true) {
        val density = view.resources.displayMetrics.density
        val startOffset = (if (slideFromTop) -14f else 12f) * density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = startOffset
        view.scaleX = 0.96f
        view.scaleY = 0.96f
        view.visibility = View.VISIBLE
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(190L)
            .setInterpolator(smoothEaseOut)
            .start()
    }

    /** Smooth fade + gentle slide out for floating HUD pills. */
    fun animateFloatingOut(view: View, slideToTop: Boolean = true, onEnd: (() -> Unit)? = null) {
        if (view.visibility != View.VISIBLE) {
            onEnd?.invoke()
            return
        }
        val density = view.resources.displayMetrics.density
        val endOffset = (if (slideToTop) -10f else 10f) * density
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .translationY(endOffset)
            .scaleX(0.96f)
            .scaleY(0.96f)
            .setDuration(150L)
            .setInterpolator(smoothEaseOut)
            .withEndAction {
                view.visibility = View.GONE
                view.alpha = 1f
                view.translationY = 0f
                view.scaleX = 1f
                view.scaleY = 1f
                onEnd?.invoke()
            }
            .start()
    }

    /** Smooth scale + fade entrance for modal cards and dialogs. */
    fun animateModalCardIn(card: View) {
        card.animate().cancel()
        card.alpha = 0f
        card.scaleX = 0.93f
        card.scaleY = 0.93f
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(210L)
            .setInterpolator(smoothEaseOut)
            .start()
    }
}
