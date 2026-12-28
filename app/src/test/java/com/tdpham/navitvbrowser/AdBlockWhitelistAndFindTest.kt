package com.tdpham.navitvbrowser

import com.tdpham.navitvbrowser.ui.FindInPageFormatter
import com.tdpham.navitvbrowser.util.EmbeddedAdBlocker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AdBlockWhitelistAndFindTest {

    @Before
    fun setUp() {
        EmbeddedAdBlocker.updateAllowedHosts(emptySet())
        EmbeddedAdBlocker.clearTab("tab-1")
        EmbeddedAdBlocker.clearTab("tab-2")
    }

    @After
    fun tearDown() {
        EmbeddedAdBlocker.updateAllowedHosts(emptySet())
        EmbeddedAdBlocker.clearTab("tab-1")
        EmbeddedAdBlocker.clearTab("tab-2")
    }

    @Test
    fun normalizeHost_stripsSchemeWwwPortAndPath() {
        assertEquals("example.com", EmbeddedAdBlocker.normalizeHost("https://www.Example.com:8443/watch?v=1#top"))
        assertEquals("news.site.org", EmbeddedAdBlocker.normalizeHost("http://news.site.org/article"))
        assertEquals("", EmbeddedAdBlocker.normalizeHost("   "))
        assertEquals("", EmbeddedAdBlocker.normalizeHost(null))
    }

    @Test
    fun allowlist_matchesExactAndSubdomainOnly() {
        EmbeddedAdBlocker.updateAllowedHosts(setOf("https://www.Example.com/path"))

        assertTrue(EmbeddedAdBlocker.isHostAllowlisted("example.com"))
        assertTrue(EmbeddedAdBlocker.isHostAllowlisted("www.example.com"))
        assertTrue(EmbeddedAdBlocker.isHostAllowlisted("player.video.example.com"))
        assertFalse(EmbeddedAdBlocker.isHostAllowlisted("notexample.com"))
        assertFalse(EmbeddedAdBlocker.isHostAllowlisted("example.com.evil.org"))
        assertFalse(EmbeddedAdBlocker.isHostAllowlisted(null))
    }

    @Test
    fun blockedCounter_tracksPerTabIndependently() {
        assertEquals(0, EmbeddedAdBlocker.getBlockedCount("tab-1"))
        assertEquals(1, EmbeddedAdBlocker.incrementBlockedCount("tab-1"))
        assertEquals(2, EmbeddedAdBlocker.incrementBlockedCount("tab-1"))
        assertEquals(1, EmbeddedAdBlocker.incrementBlockedCount("tab-2"))

        assertEquals(2, EmbeddedAdBlocker.getBlockedCount("tab-1"))
        assertEquals(1, EmbeddedAdBlocker.getBlockedCount("tab-2"))

        EmbeddedAdBlocker.resetBlockedCount("tab-1")
        assertEquals(0, EmbeddedAdBlocker.getBlockedCount("tab-1"))
        assertEquals(1, EmbeddedAdBlocker.getBlockedCount("tab-2"))

        EmbeddedAdBlocker.clearTab("tab-2")
        assertEquals(0, EmbeddedAdBlocker.getBlockedCount("tab-2"))
    }

    @Test
    fun findInPageFormatter_formatsMatchIndicators() {
        assertEquals("", FindInPageFormatter.formatMatchCount("", 0, 5))
        assertEquals("", FindInPageFormatter.formatMatchCount("   ", 0, 5))
        assertEquals("0/0", FindInPageFormatter.formatMatchCount("tv", 0, 0))
        assertEquals("1/4", FindInPageFormatter.formatMatchCount("tv", 0, 4))
        assertEquals("3/4", FindInPageFormatter.formatMatchCount("tv", 2, 4))
        assertEquals("4/4", FindInPageFormatter.formatMatchCount("tv", 99, 4))
        assertEquals("1/4", FindInPageFormatter.formatMatchCount("tv", -3, 4))
    }
}
