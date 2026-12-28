package com.tdpham.navitvbrowser

import com.tdpham.navitvbrowser.browser.DashboardPersonalizer
import com.tdpham.navitvbrowser.browser.PrivateSessionPolicy
import com.tdpham.navitvbrowser.companion.PhoneCompanionProtocol
import com.tdpham.navitvbrowser.util.SearchEngine
import com.tdpham.navitvbrowser.util.UrlUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateModeAndSearchEngineTest {

    @Test
    fun searchEngine_fromId_resolvesKnownAndFallsBackToGoogle() {
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId("google"))
        assertEquals(SearchEngine.DUCKDUCKGO, SearchEngine.fromId("duckduckgo"))
        assertEquals(SearchEngine.BING, SearchEngine.fromId("BING"))
        assertEquals(SearchEngine.BRAVE, SearchEngine.fromId("  brave  "))
        assertEquals(SearchEngine.YOUTUBE, SearchEngine.fromId("youtube"))
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId(null))
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId("unknown_engine"))
    }

    @Test
    fun urlUtils_resolveInput_usesSelectedSearchEngineOnlyForSearchQueries() {
        assertEquals(
            "https://duckduckgo.com/?q=android+tv+news",
            UrlUtils.resolveInput("android tv news", SearchEngine.DUCKDUCKGO)
        )
        assertEquals(
            "https://www.youtube.com/results?search_query=4k+nature",
            UrlUtils.resolveInput("4k nature", SearchEngine.YOUTUBE)
        )
        assertEquals(
            "https://search.brave.com/search?q=kotlin+tips",
            UrlUtils.resolveInput("kotlin tips", SearchEngine.BRAVE)
        )
        // Direct domains and full URLs remain unaffected by the search engine choice
        assertEquals(
            "https://example.org/docs",
            UrlUtils.resolveInput("example.org/docs", SearchEngine.BING)
        )
        assertEquals(
            "https://www.wikipedia.org",
            UrlUtils.resolveInput("https://www.wikipedia.org", SearchEngine.DUCKDUCKGO)
        )
    }

    @Test
    fun phoneCompanion_parseCommand_honorsCustomSearchEngineAndRejectsUnsafeSchemes() {
        val cmd = PhoneCompanionProtocol.parseCommand(
            mapOf("type" to "open_url", "value" to "movie trailers", "newTab" to "true"),
            searchEngine = SearchEngine.YOUTUBE
        )
        assertNotNull(cmd)
        val openUrl = cmd as PhoneCompanionProtocol.CompanionCommand.OpenUrl
        assertEquals("https://www.youtube.com/results?search_query=movie+trailers", openUrl.resolvedUrl)
        assertTrue(openUrl.openInNewTab)

        assertNull(
            PhoneCompanionProtocol.sanitizeOpenUrlInput("javascript:alert(1)", SearchEngine.DUCKDUCKGO)
        )
        assertNull(
            PhoneCompanionProtocol.sanitizeOpenUrlInput("file:///etc/hosts", SearchEngine.BRAVE)
        )
    }

    @Test
    fun privateSessionPolicy_enforcesHistorySkipAndAutoWipeLifecycle() {
        val policy = PrivateSessionPolicy()

        // Normal browsing defaults
        assertFalse(policy.isPrivateMode)
        assertTrue(policy.shouldRecordHistory())
        assertTrue(policy.shouldRecordSiteActivity())
        assertTrue(policy.shouldPersistTabSession())
        assertTrue(policy.shouldShowHistorySuggestions())
        assertTrue(policy.shouldSaveFormData())
        assertFalse(policy.shouldRedactDashboardRecents())
        assertFalse(policy.shouldAutoWipeOnTerminate())

        // Enter Private Mode
        assertTrue(policy.enterPrivateMode())
        assertFalse(policy.enterPrivateMode()) // idempotent
        assertTrue(policy.isPrivateMode)
        assertFalse(policy.shouldRecordHistory())
        assertFalse(policy.shouldRecordSiteActivity())
        assertFalse(policy.shouldPersistTabSession())
        assertFalse(policy.shouldShowHistorySuggestions())
        assertFalse(policy.shouldSaveFormData())
        assertTrue(policy.shouldRedactDashboardRecents())
        assertTrue(policy.shouldAutoWipeOnTerminate())

        // Exit Private Mode triggers wipe and restores normal behavior
        assertTrue(policy.exitPrivateMode())
        assertFalse(policy.exitPrivateMode()) // idempotent
        assertFalse(policy.isPrivateMode)
        assertFalse(policy.shouldAutoWipeOnTerminate())
        assertTrue(policy.shouldRecordHistory())
        assertTrue(policy.shouldPersistTabSession())
    }

    @Test
    fun dashboardPersonalizer_redactsRecentsDuringPrivateMode() {
        val bookmarks = listOf("YouTube" to "https://www.youtube.com")
        val history = listOf("Private Look" to "https://secret.example.com/page")

        val normalJson = DashboardPersonalizer.buildPersonalDashboardJson(
            rawBookmarks = bookmarks,
            rawHistory = history,
            isPhoneCompanionLive = false,
            isPrivateMode = false
        )
        assertTrue(normalJson.contains("\"privateMode\":false"))
        assertTrue(normalJson.contains("secret.example.com"))

        val privateJson = DashboardPersonalizer.buildPersonalDashboardJson(
            rawBookmarks = bookmarks,
            rawHistory = history,
            isPhoneCompanionLive = false,
            isPrivateMode = true
        )
        assertTrue(privateJson.contains("\"privateMode\":true"))
        assertTrue(privateJson.contains("youtube.com"))
        assertFalse(privateJson.contains("secret.example.com"))
        assertTrue(privateJson.contains("\"recents\":[]"))
    }
}
