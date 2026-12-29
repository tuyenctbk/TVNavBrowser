package com.tdpham.navitvbrowser

import com.tdpham.navitvbrowser.browser.ClosedTabStack
import com.tdpham.navitvbrowser.util.DownloadFormatHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsAndClosedTabsTest {

    @Test
    fun closedTabStack_popsLifoAndEnforcesCap() {
        val stack = ClosedTabStack(maxSize = 3)
        assertTrue(stack.isEmpty())

        assertTrue(stack.push("https://one.example", "One"))
        assertTrue(stack.push("https://two.example", "Two"))
        assertTrue(stack.push("https://three.example", "Three"))
        assertTrue(stack.push("https://four.example", "Four"))

        assertEquals(3, stack.size())
        assertEquals("https://four.example", stack.pop()?.url)
        assertEquals("https://three.example", stack.pop()?.url)
        assertEquals("https://two.example", stack.pop()?.url)
        assertNull(stack.pop())
        assertTrue(stack.isEmpty())
    }

    @Test
    fun closedTabStack_ignoresPrivateDashboardBlankAndDuplicateTop() {
        val stack = ClosedTabStack()
        assertFalse(stack.push("https://secret.example", "Secret", isPrivate = true))
        assertFalse(stack.push("file:///android_asset/dashboard.html", "Home"))
        assertFalse(stack.push("about:blank", "Blank"))
        assertFalse(stack.push("javascript:void(0)", "JS"))
        assertFalse(stack.push("   ", "Empty"))
        assertTrue(stack.isEmpty())

        assertTrue(stack.push("https://news.example", "News"))
        assertFalse(stack.push("https://news.example", "News Duplicate"))
        assertEquals(1, stack.size())
    }

    @Test
    fun downloadFormatHelper_formatsBytesProgressAndMime() {
        assertEquals("0 B", DownloadFormatHelper.formatBytes(0L))
        assertEquals("512 B", DownloadFormatHelper.formatBytes(512L))
        assertEquals("1.5 KB", DownloadFormatHelper.formatBytes(1536L))
        assertEquals("2.0 MB", DownloadFormatHelper.formatBytes(2L * 1024L * 1024L))

        assertEquals(-1, DownloadFormatHelper.computeProgressPercent(100L, -1L))
        assertEquals(-1, DownloadFormatHelper.computeProgressPercent(100L, 0L))
        assertEquals(50, DownloadFormatHelper.computeProgressPercent(50L, 100L))
        assertEquals(100, DownloadFormatHelper.computeProgressPercent(150L, 100L))
        assertEquals(0, DownloadFormatHelper.computeProgressPercent(-10L, 100L))

        assertEquals("*/*", DownloadFormatHelper.normalizeMimeType(""))
        assertEquals("*/*", DownloadFormatHelper.normalizeMimeType(null))
        assertEquals("application/pdf", DownloadFormatHelper.normalizeMimeType(" application/pdf "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun closedTabStack_rejectsNonPositiveMaxSize() {
        ClosedTabStack(maxSize = 0)
    }
}
