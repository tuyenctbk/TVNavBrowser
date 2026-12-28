package com.tdpham.navitvbrowser

import com.tdpham.navitvbrowser.ui.SleepTimerMath
import com.tdpham.navitvbrowser.util.EmbeddedAdBlocker
import org.junit.Assert.assertEquals
import org.junit.Test

class SleepTimerAndSitePrefsTest {

    @Test
    fun computeRemainingMs_neverGoesNegative() {
        assertEquals(60_000L, SleepTimerMath.computeRemainingMs(100_000L, 40_000L))
        assertEquals(0L, SleepTimerMath.computeRemainingMs(40_000L, 40_000L))
        assertEquals(0L, SleepTimerMath.computeRemainingMs(20_000L, 50_000L))
    }

    @Test
    fun addMinutes_clampsToMaximum() {
        val thirtyMin = SleepTimerMath.addMinutes(0L, 30)
        assertEquals(30 * 60_000L, thirtyMin)

        val extended = SleepTimerMath.addMinutes(thirtyMin, SleepTimerMath.EXTEND_STEP_MINUTES)
        assertEquals(45 * 60_000L, extended)

        val capped = SleepTimerMath.addMinutes(230 * 60_000L, 60)
        assertEquals(SleepTimerMath.MAX_TIMER_MINUTES * 60_000L, capped)
    }

    @Test
    fun formatRemaining_handlesSecondsMinutesAndHours() {
        assertEquals("00:00", SleepTimerMath.formatRemaining(0L))
        assertEquals("00:01", SleepTimerMath.formatRemaining(100L))
        assertEquals("14:59", SleepTimerMath.formatRemaining((14 * 60 + 59) * 1000L))
        assertEquals("1:05:12", SleepTimerMath.formatRemaining((3600 + 5 * 60 + 12) * 1000L))
    }

    @Test
    fun formatBadgeMinutes_formatsCompactMenuLabels() {
        assertEquals("", SleepTimerMath.formatBadgeMinutes(0L))
        assertEquals("1m", SleepTimerMath.formatBadgeMinutes(10_000L))
        assertEquals("30m", SleepTimerMath.formatBadgeMinutes(30 * 60_000L))
        assertEquals("1h", SleepTimerMath.formatBadgeMinutes(60 * 60_000L))
        assertEquals("1h 15m", SleepTimerMath.formatBadgeMinutes(75 * 60_000L))
    }

    @Test
    fun hostNormalization_unifiesWwwAndCaseForSiteViewMemory() {
        assertEquals("example.com", EmbeddedAdBlocker.normalizeHost("WWW.Example.COM"))
        assertEquals("example.com", EmbeddedAdBlocker.normalizeHost("example.com"))
        assertEquals("youtube.com", EmbeddedAdBlocker.normalizeHost("https://www.youtube.com/watch?v=123"))
    }
}
