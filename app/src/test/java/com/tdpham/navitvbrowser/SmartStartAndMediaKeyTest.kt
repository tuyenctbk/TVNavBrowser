package com.tdpham.navitvbrowser

import android.view.KeyEvent
import com.tdpham.navitvbrowser.browser.DashboardPersonalizer
import com.tdpham.navitvbrowser.browser.WebMediaKeyController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartStartAndMediaKeyTest {

    // -------------------------------------------------------------------------
    // Smart Start Page Personalizer Tests
    // -------------------------------------------------------------------------

    @Test
    fun `buildBookmarksShortcuts deduplicates URLs, filters non-http assets, and creates monograms`() {
        val raw = listOf(
            "Start Page" to "file:///android_asset/dashboard.html",
            "YouTube TV" to "https://www.youtube.com/",
            "YouTube Duplicate" to "https://www.youtube.com",
            "Bad Link" to "javascript:alert(1)",
            "" to "https://news.ycombinator.com/news"
        )
        val result = DashboardPersonalizer.buildBookmarksShortcuts(raw, maxItems = 8)
        assertEquals(2, result.size)
        assertEquals("YouTube TV", result[0].title)
        assertEquals("youtube.com", result[0].host)
        assertEquals("Y", result[0].monogram)

        assertEquals("news.ycombinator.com", result[1].title)
        assertEquals("N", result[1].monogram)
    }

    @Test
    fun `buildRecentShortcuts excludes pinned bookmarks and deduplicates by host`() {
        val rawHistory = listOf(
            "YouTube Home" to "https://www.youtube.com/",
            "Reddit Tech" to "https://www.reddit.com/r/androidtv",
            "Reddit News" to "https://www.reddit.com/r/news",
            "Wikipedia" to "https://en.wikipedia.org/wiki/Android_TV"
        )
        val recents = DashboardPersonalizer.buildRecentShortcuts(
            rawHistory = rawHistory,
            excludeUrls = setOf("https://www.youtube.com"),
            maxItems = 8
        )
        assertEquals(2, recents.size)
        assertEquals("reddit.com", recents[0].host)
        assertEquals("en.wikipedia.org", recents[1].host)
    }

    @Test
    fun `buildPersonalDashboardJson escapes XSS payloads and includes phoneLive flag`() {
        val json = DashboardPersonalizer.buildPersonalDashboardJson(
            rawBookmarks = listOf("</script><img src=x>" to "https://example.com/a?b=1&c=2"),
            rawHistory = listOf("Docs" to "https://developer.android.com/tv"),
            isPhoneCompanionLive = true
        )
        assertTrue(json.startsWith("{\"phoneLive\":true,"))
        assertFalse(json.contains("</script>"))
        assertTrue(json.contains("\\u003c/script\\u003e"))
        assertTrue(json.contains("\"developer.android.com\""))
    }

    // -------------------------------------------------------------------------
    // TV Remote Media Key Controller Tests
    // -------------------------------------------------------------------------

    @Test
    fun `mapKeyCodeToCommand maps all standard Android TV media keys`() {
        assertEquals(
            WebMediaKeyController.MediaCommand.TOGGLE_PLAY_PAUSE,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        )
        assertEquals(
            WebMediaKeyController.MediaCommand.PLAY,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_PLAY)
        )
        assertEquals(
            WebMediaKeyController.MediaCommand.PAUSE,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_PAUSE)
        )
        assertEquals(
            WebMediaKeyController.MediaCommand.REWIND,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_REWIND)
        )
        assertEquals(
            WebMediaKeyController.MediaCommand.FAST_FORWARD,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        )
        assertEquals(
            WebMediaKeyController.MediaCommand.STOP,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_STOP)
        )
        assertEquals(
            WebMediaKeyController.MediaCommand.NEXT_TRACK,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_NEXT)
        )
        assertEquals(
            WebMediaKeyController.MediaCommand.PREVIOUS_TRACK,
            WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        )
        assertNull(WebMediaKeyController.mapKeyCodeToCommand(KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test
    fun `parseJsOutcome parses quoted evaluateJavascript results safely`() {
        assertEquals(WebMediaKeyController.MediaOutcome.PLAYING, WebMediaKeyController.parseJsOutcome("\"playing\""))
        assertEquals(WebMediaKeyController.MediaOutcome.PAUSED, WebMediaKeyController.parseJsOutcome("\"paused\""))
        assertEquals(WebMediaKeyController.MediaOutcome.REWOUND, WebMediaKeyController.parseJsOutcome("\"rewound\""))
        assertEquals(WebMediaKeyController.MediaOutcome.FORWARDED, WebMediaKeyController.parseJsOutcome("\"forwarded\""))
        assertEquals(WebMediaKeyController.MediaOutcome.STOPPED, WebMediaKeyController.parseJsOutcome("\"stopped\""))
        assertEquals(WebMediaKeyController.MediaOutcome.NO_MEDIA, WebMediaKeyController.parseJsOutcome("\"no_media\""))
        assertEquals(WebMediaKeyController.MediaOutcome.NO_MEDIA, WebMediaKeyController.parseJsOutcome(null))
    }

    @Test
    fun `buildMediaControlScript embeds clamped step seconds and command`() {
        val script = WebMediaKeyController.buildMediaControlScript(
            WebMediaKeyController.MediaCommand.FAST_FORWARD,
            seekSeconds = 15
        )
        assertTrue(script.contains("var cmd = \"fast_forward\";"))
        assertTrue(script.contains("var step = 15;"))
        assertTrue(script.contains("shadowRoot"))
    }
}
