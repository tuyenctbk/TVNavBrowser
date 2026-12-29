package com.tdpham.navitvbrowser.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.tdpham.navitvbrowser.R
import java.util.Locale
import kotlin.math.ceil

/**
 * Pure-Kotlin formatting and math helpers for the TV Sleep Timer.
 */
object SleepTimerMath {
    val PRESET_MINUTES: List<Int> = listOf(15, 30, 60, 90)
    const val EXTEND_STEP_MINUTES = 15
    const val MAX_TIMER_MINUTES = 240

    fun computeRemainingMs(deadlineElapsedMs: Long, nowElapsedMs: Long): Long {
        return (deadlineElapsedMs - nowElapsedMs).coerceAtLeast(0L)
    }

    fun addMinutes(currentRemainingMs: Long, extraMinutes: Int): Long {
        val maxMs = MAX_TIMER_MINUTES * 60_000L
        return (currentRemainingMs.coerceAtLeast(0L) + extraMinutes * 60_000L).coerceAtMost(maxMs)
    }

    fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = ceil(remainingMs.coerceAtLeast(0L) / 1000.0).toLong()
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatBadgeMinutes(remainingMs: Long): String {
        val clamped = remainingMs.coerceAtLeast(0L)
        if (clamped == 0L) return ""
        val totalMinutes = ceil(clamped / 60_000.0).toLong().coerceAtLeast(1L)
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return when {
            hours > 0L && mins > 0L -> "${hours}h ${mins}m"
            hours > 0L -> "${hours}h"
            else -> "${totalMinutes}m"
        }
    }
}

/**
 * Self-contained controller for the TV Sleep Timer countdown banner and automatic shutdown.
 * Uses [SystemClock.elapsedRealtime] so system clock adjustments never skew the timer.
 */
class SleepTimerController(
    private val context: Context,
    private val banner: View,
    private val onStateChanged: () -> Unit,
    private val onTimerExpired: () -> Unit
) {
    private val tvBannerText: TextView = banner.findViewById(R.id.tvSleepTimerBannerText)
    private val btnExtend: Button = banner.findViewById(R.id.btnSleepTimerExtend)
    private val btnCancel: Button = banner.findViewById(R.id.btnSleepTimerCancel)

    private val handler = Handler(Looper.getMainLooper())
    private var deadlineElapsedMs: Long = 0L
    private var isRunning: Boolean = false
    private var lastBadgeText: String? = null

    val isActive: Boolean
        get() = isRunning && getRemainingMs() > 0L

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val remaining = getRemainingMs()
            if (remaining <= 0L) {
                isRunning = false
                deadlineElapsedMs = 0L
                lastBadgeText = null
                banner.visibility = View.GONE
                onStateChanged()
                onTimerExpired()
                return
            }
            updateBannerUi(remaining)
            val currentBadge = getBadgeText()
            if (currentBadge != lastBadgeText) {
                lastBadgeText = currentBadge
                onStateChanged()
            }
            handler.postDelayed(this, 1000L)
        }
    }

    init {
        FocusAnimationHelper.applyAll(btnExtend, btnCancel)
        applyTheme()
        btnExtend.setOnClickListener {
            extendByMinutes(SleepTimerMath.EXTEND_STEP_MINUTES)
        }
        btnCancel.setOnClickListener {
            cancel()
        }
    }

    fun applyTheme() {
        val btnBg = ThemeHelper.getToolbarButtonBackground(context)
        btnExtend.setBackgroundResource(btnBg)
        btnCancel.setBackgroundResource(btnBg)
        // Banner always uses deep teal-navy surface (bg_sleep_timer_banner) for calm night-time legibility
        tvBannerText.setTextColor(0xFFF0F9FF.toInt())
        btnExtend.setTextColor(0xFFFFFFFF.toInt())
        btnCancel.setTextColor(0xFFFFFFFF.toInt())
    }

    fun getRemainingMs(): Long {
        if (!isRunning) return 0L
        return SleepTimerMath.computeRemainingMs(deadlineElapsedMs, SystemClock.elapsedRealtime())
    }

    fun getBadgeText(): String? {
        if (!isRunning) return null
        val text = SleepTimerMath.formatBadgeMinutes(getRemainingMs())
        return text.ifBlank { null }
    }

    fun start(minutes: Int) {
        if (minutes <= 0) {
            cancel()
            return
        }
        val clampedMs = SleepTimerMath.addMinutes(0L, minutes)
        deadlineElapsedMs = SystemClock.elapsedRealtime() + clampedMs
        isRunning = true
        lastBadgeText = getBadgeText()
        banner.animate().cancel()
        if (banner.visibility != View.VISIBLE) {
            banner.alpha = 0f
            banner.visibility = View.VISIBLE
        }
        banner.animate().alpha(1f).setDuration(180L).start()
        updateBannerUi(clampedMs)
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, 1000L)
        onStateChanged()
    }

    fun extendByMinutes(extraMinutes: Int) {
        if (!isRunning) {
            start(extraMinutes)
            return
        }
        val nextRemaining = SleepTimerMath.addMinutes(getRemainingMs(), extraMinutes)
        deadlineElapsedMs = SystemClock.elapsedRealtime() + nextRemaining
        lastBadgeText = getBadgeText()
        updateBannerUi(nextRemaining)
        onStateChanged()
    }

    fun cancel(notify: Boolean = true) {
        val wasRunning = isRunning
        isRunning = false
        deadlineElapsedMs = 0L
        lastBadgeText = null
        handler.removeCallbacks(tickRunnable)
        banner.animate().cancel()
        if (banner.visibility == View.VISIBLE) {
            banner.animate().alpha(0f).setDuration(140L).withEndAction {
                banner.visibility = View.GONE
                banner.alpha = 1f
            }.start()
        } else {
            banner.visibility = View.GONE
            banner.alpha = 1f
        }
        if (wasRunning && notify) {
            onStateChanged()
        }
    }

    fun destroy() {
        isRunning = false
        deadlineElapsedMs = 0L
        lastBadgeText = null
        handler.removeCallbacks(tickRunnable)
        banner.animate().cancel()
    }

    private fun updateBannerUi(remainingMs: Long) {
        val formatted = SleepTimerMath.formatRemaining(remainingMs)
        tvBannerText.text = context.getString(R.string.sleep_timer_banner_text, formatted)
        val canExtend = remainingMs < SleepTimerMath.MAX_TIMER_MINUTES * 60_000L - 30_000L
        btnExtend.isEnabled = canExtend
        btnExtend.alpha = if (canExtend) 1f else 0.45f
    }
}
