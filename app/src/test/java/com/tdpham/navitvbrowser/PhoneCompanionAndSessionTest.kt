package com.tdpham.navitvbrowser

import com.tdpham.navitvbrowser.browser.TabSessionSerializer
import com.tdpham.navitvbrowser.companion.PhoneCompanionProtocol
import com.tdpham.navitvbrowser.util.AppPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class PhoneCompanionAndSessionTest {

    // -------------------------------------------------------------------------
    // Phone Companion Protocol Tests
    // -------------------------------------------------------------------------

    @Test
    fun `session token generation produces 32 hex chars and constant-time validation works`() {
        val tokenA = PhoneCompanionProtocol.generateSessionToken()
        val tokenB = PhoneCompanionProtocol.generateSessionToken()

        assertEquals(32, tokenA.length)
        assertNotEquals(tokenA, tokenB)
        assertTrue(PhoneCompanionProtocol.isValidToken(tokenA, tokenA))
        assertFalse(PhoneCompanionProtocol.isValidToken(tokenA, tokenB))
        assertFalse(PhoneCompanionProtocol.isValidToken(tokenA, ""))
        assertFalse(PhoneCompanionProtocol.isValidToken(tokenA, null))
    }

    @Test
    fun `readHttpRequest parses POST body and headers cleanly`() {
        val body = "type=open_url&value=https%3A%2F%2Fyoutube.com&newTab=true&token=abc123"
        val rawHttp = buildString {
            append("POST /api/command HTTP/1.1\r\n")
            append("Host: 192.168.1.50:8765\r\n")
            append("X-Companion-Token: abc123\r\n")
            append("Content-Length: ${body.toByteArray(StandardCharsets.UTF_8).size}\r\n")
            append("\r\n")
            append(body)
        }
        val stream = BufferedInputStream(ByteArrayInputStream(rawHttp.toByteArray(StandardCharsets.UTF_8)))
        val req = PhoneCompanionProtocol.readHttpRequest(stream)

        assertNotNull(req)
        assertEquals("POST", req!!.method)
        assertEquals("/api/command", req.path)
        assertEquals("abc123", req.headers[PhoneCompanionProtocol.TOKEN_HEADER])
        assertEquals(body, req.body)

        val params = PhoneCompanionProtocol.parseQueryString(req.body)
        val cmd = PhoneCompanionProtocol.parseCommand(params)
        assertTrue(cmd is PhoneCompanionProtocol.CompanionCommand.OpenUrl)
        val openCmd = cmd as PhoneCompanionProtocol.CompanionCommand.OpenUrl
        assertEquals("https://youtube.com", openCmd.resolvedUrl)
        assertTrue(openCmd.openInNewTab)
    }

    @Test
    fun `readHttpRequest rejects oversized request bodies`() {
        val rawHttp = "POST /api/command HTTP/1.1\r\nContent-Length: 99999\r\n\r\nhello"
        val stream = BufferedInputStream(ByteArrayInputStream(rawHttp.toByteArray(StandardCharsets.UTF_8)))
        val req = PhoneCompanionProtocol.readHttpRequest(stream)
        assertNull(req)
    }

    @Test
    fun `sanitizeOpenUrlInput blocks dangerous schemes and resolves search or domains`() {
        assertNull(PhoneCompanionProtocol.sanitizeOpenUrlInput("javascript:alert(1)"))
        assertNull(PhoneCompanionProtocol.sanitizeOpenUrlInput("file:///etc/hosts"))
        assertNull(PhoneCompanionProtocol.sanitizeOpenUrlInput("content://settings/secure"))
        assertNull(PhoneCompanionProtocol.sanitizeOpenUrlInput("data:text/html,<h1>x</h1>"))
        assertNull(PhoneCompanionProtocol.sanitizeOpenUrlInput("   "))

        assertEquals("https://wikipedia.org", PhoneCompanionProtocol.sanitizeOpenUrlInput("wikipedia.org"))
        val searchUrl = PhoneCompanionProtocol.sanitizeOpenUrlInput("android tv movies")
        assertNotNull(searchUrl)
        assertTrue(searchUrl!!.startsWith("https://"))
    }

    @Test
    fun `parseCommand supports type_text and remote_action`() {
        val typeCmd = PhoneCompanionProtocol.parseCommand(
            mapOf("type" to "type_text", "value" to "hello world", "submit" to "false")
        ) as? PhoneCompanionProtocol.CompanionCommand.TypeText
        assertNotNull(typeCmd)
        assertEquals("hello world", typeCmd!!.text)
        assertFalse(typeCmd.submit)

        val remoteCmd = PhoneCompanionProtocol.parseCommand(
            mapOf("type" to "remote_action", "action" to "scroll_down")
        ) as? PhoneCompanionProtocol.CompanionCommand.RemoteAction
        assertNotNull(remoteCmd)
        assertEquals(PhoneCompanionProtocol.ActionType.SCROLL_DOWN, remoteCmd!!.action)

        assertNull(PhoneCompanionProtocol.parseCommand(mapOf("type" to "remote_action", "action" to "reboot")))
    }

    @Test
    fun `buildCompanionHtml escapes special HTML characters in page title and URL`() {
        val html = PhoneCompanionProtocol.buildCompanionHtml(
            token = "tok123",
            currentTitle = "<script>alert('x')</script>",
            currentUrl = "https://example.com/?a=1&b=\"2\""
        )
        assertFalse(html.contains("<script>alert('x')</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;"))
        assertTrue(html.contains("const TOKEN = \"tok123\";"))
    }

    @Test
    fun `buildCompanionHtml supports localized CompanionStrings with quotes and apostrophes`() {
        val localized = PhoneCompanionProtocol.CompanionStrings(
            htmlLang = "fr",
            heading = "Saisie téléphone \"NaviTV\"",
            toastEnterUrl = "Saisissez d'abord un lien",
            openOnTv = "Ouvrir sur TV <Go>"
        )
        val html = PhoneCompanionProtocol.buildCompanionHtml(
            token = "tok123",
            currentTitle = "Accueil",
            currentUrl = "https://example.org",
            strings = localized
        )
        assertTrue(html.contains("<html lang=\"fr\">"))
        assertTrue(html.contains("Saisie téléphone &quot;NaviTV&quot;"))
        assertTrue(html.contains("Ouvrir sur TV &lt;Go&gt;"))
        assertTrue(html.contains("const MSG_ENTER_URL = \"Saisissez d'abord un lien\";"))
    }

    // -------------------------------------------------------------------------
    // Persistent Tab Session Serialization Tests
    // -------------------------------------------------------------------------

    @Test
    fun `TabSessionSerializer round-trips tabs with special characters and active index`() {
        val tabs = listOf(
            TabSessionSerializer.SavedTabEntry(AppPreferences.DASHBOARD_ASSET_URL, "Start Page"),
            TabSessionSerializer.SavedTabEntry("https://youtube.com/watch?v=123", "Line1\tTabbed\nTitle\\Slash"),
            TabSessionSerializer.SavedTabEntry("https://news.ycombinator.com", "Hacker News")
        )
        val encoded = TabSessionSerializer.serialize(tabs, activeIndex = 2, maxTabs = 6, savedAtMs = 1700000000000L)
        assertTrue(encoded.isNotEmpty())

        val decoded = TabSessionSerializer.deserialize(encoded, maxTabs = 6)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.tabs.size)
        assertEquals(2, decoded.activeIndex)
        assertEquals(1700000000000L, decoded.savedAtMs)
        assertEquals("Line1\tTabbed\nTitle\\Slash", decoded.tabs[1].title)
        assertEquals("https://news.ycombinator.com", decoded.tabs[2].url)
    }

    @Test
    fun `TabSessionSerializer filters unsafe URLs, clamps active index, and respects maxTabs`() {
        val tabs = listOf(
            TabSessionSerializer.SavedTabEntry("javascript:void(0)", "Bad"),
            TabSessionSerializer.SavedTabEntry("https://one.example", "One"),
            TabSessionSerializer.SavedTabEntry("https://two.example", "Two"),
            TabSessionSerializer.SavedTabEntry("https://three.example", "Three")
        )
        val encoded = TabSessionSerializer.serialize(tabs, activeIndex = 99, maxTabs = 2)
        val decoded = TabSessionSerializer.deserialize(encoded, maxTabs = 2)

        assertNotNull(decoded)
        assertEquals(2, decoded!!.tabs.size)
        assertEquals("https://one.example", decoded.tabs[0].url)
        assertEquals("https://two.example", decoded.tabs[1].url)
        assertEquals(1, decoded.activeIndex)
    }

    @Test
    fun `TabSessionSerializer returns null for corrupt or empty payloads`() {
        assertNull(TabSessionSerializer.deserialize(null))
        assertNull(TabSessionSerializer.deserialize(""))
        assertNull(TabSessionSerializer.deserialize("invalid-header"))
        assertNull(TabSessionSerializer.deserialize("v99|0|123\nhttps://example.com\tTest"))
    }

    @Test
    fun `TabSessionSerializer remaps activeIndex when preceding tabs are dropped`() {
        val tabs = listOf(
            TabSessionSerializer.SavedTabEntry("about:blank", "Blank"),
            TabSessionSerializer.SavedTabEntry("https://a.example", "A"),
            TabSessionSerializer.SavedTabEntry("https://b.example", "B")
        )
        val encoded = TabSessionSerializer.serialize(tabs, activeIndex = 1, maxTabs = 6)
        val decoded = TabSessionSerializer.deserialize(encoded, maxTabs = 6)
        assertNotNull(decoded)
        assertEquals(2, decoded!!.tabs.size)
        assertEquals(0, decoded.activeIndex)
        assertEquals("https://a.example", decoded.tabs[decoded.activeIndex].url)

        val rawWithInvalidPrefix = "v1|1|1234\njavascript:alert(1)\tBad\nhttps://a.example\tA\nhttps://b.example\tB"
        val decodedRaw = TabSessionSerializer.deserialize(rawWithInvalidPrefix, maxTabs = 6)
        assertNotNull(decodedRaw)
        assertEquals(2, decodedRaw!!.tabs.size)
        assertEquals(0, decodedRaw.activeIndex)
        assertEquals("https://a.example", decodedRaw.tabs[decodedRaw.activeIndex].url)
    }

    @Test
    fun `readHttpRequest rejects malformed content-length, transfer-encoding, and truncated body`() {
        val badLen = "POST /api/command HTTP/1.1\r\nContent-Length: abc\r\n\r\nhello"
        assertNull(PhoneCompanionProtocol.readHttpRequest(BufferedInputStream(ByteArrayInputStream(badLen.toByteArray(StandardCharsets.UTF_8)))))

        val overflowLen = "POST /api/command HTTP/1.1\r\nContent-Length: 999999999999\r\n\r\nhello"
        assertNull(PhoneCompanionProtocol.readHttpRequest(BufferedInputStream(ByteArrayInputStream(overflowLen.toByteArray(StandardCharsets.UTF_8)))))

        val chunked = "POST /api/command HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n"
        assertNull(PhoneCompanionProtocol.readHttpRequest(BufferedInputStream(ByteArrayInputStream(chunked.toByteArray(StandardCharsets.UTF_8)))))

        val truncated = "POST /api/command HTTP/1.1\r\nContent-Length: 20\r\n\r\nshort"
        assertNull(PhoneCompanionProtocol.readHttpRequest(BufferedInputStream(ByteArrayInputStream(truncated.toByteArray(StandardCharsets.UTF_8)))))
    }

    @Test
    fun `escapeJson escapes script breakout and line separator characters`() {
        val escaped = PhoneCompanionProtocol.escapeJson("</script>&\u2028\u2029")
        assertFalse(escaped.contains("<"))
        assertFalse(escaped.contains(">"))
        assertFalse(escaped.contains("&"))
        assertFalse(escaped.contains("\u2028"))
        assertFalse(escaped.contains("\u2029"))
        assertEquals("\\u003c/script\\u003e\\u0026\\u2028\\u2029", escaped)
    }
}
