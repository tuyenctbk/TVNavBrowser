package com.tdpham.navitvbrowser.companion

import android.content.Context
import com.tdpham.navitvbrowser.R
import com.tdpham.navitvbrowser.util.UrlUtils
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Pure-Kotlin HTTP/protocol utilities for the local Wi-Fi Phone-to-TV Companion.
 * Keeps request parsing, token authentication, URL sanitization, and mobile HTML
 * rendering cleanly testable on the local JVM.
 */
object PhoneCompanionProtocol {

    const val MAX_HEADER_BYTES = 4096
    const val MAX_BODY_BYTES = 8192
    const val TOKEN_HEADER = "x-companion-token"
    private const val MAX_TEXT_LENGTH = 2048

    private val secureRandom = SecureRandom()

    data class HttpRequest(
        val method: String,
        val path: String,
        val queryParams: Map<String, String>,
        val headers: Map<String, String>,
        val body: String
    )

    sealed class CompanionCommand {
        data class OpenUrl(val resolvedUrl: String, val openInNewTab: Boolean) : CompanionCommand()
        data class TypeText(val text: String, val submit: Boolean) : CompanionCommand()
        data class RemoteAction(val action: ActionType) : CompanionCommand()
    }

    enum class ActionType(val wireName: String) {
        BACK("back"),
        FORWARD("forward"),
        REFRESH("refresh"),
        HOME("home"),
        SCROLL_UP("scroll_up"),
        SCROLL_DOWN("scroll_down"),
        FULLSCREEN("fullscreen");

        companion object {
            fun fromWireName(value: String?): ActionType? {
                val normalized = value?.trim()?.lowercase() ?: return null
                return entries.firstOrNull { it.wireName == normalized }
            }
        }
    }

    fun generateSessionToken(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun isValidToken(expected: String, provided: String?): Boolean {
        if (expected.isBlank() || provided.isNullOrBlank()) return false
        val expectedBytes = expected.toByteArray(StandardCharsets.UTF_8)
        val providedBytes = provided.trim().toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(expectedBytes, providedBytes)
    }

    /**
     * Reads and parses a single HTTP/1.x request with strict header and body size caps.
     * Returns null when the stream is closed, malformed, or exceeds safety limits.
     */
    fun readHttpRequest(
        input: BufferedInputStream,
        timeoutMs: Long = 5000L,
        onUpdateSocketTimeout: ((Int) -> Unit)? = null
    ): HttpRequest? {
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        fun checkRemainingBudget(): Boolean {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime())
            if (remainingMs <= 0L) return false
            onUpdateSocketTimeout?.invoke(remainingMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            return true
        }

        val headerBuffer = ByteArrayOutputStream()
        var matched = 0
        while (headerBuffer.size() < MAX_HEADER_BYTES) {
            if (!checkRemainingBudget()) return null
            val b = input.read()
            if (b == -1) return null
            headerBuffer.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        if (matched != 4) return null

        val headerText = headerBuffer.toString(StandardCharsets.UTF_8.name())
        val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val requestLineParts = lines[0].split(" ")
        if (requestLineParts.size < 2) return null

        val method = requestLineParts[0].trim().uppercase()
        val rawTarget = requestLineParts[1].trim()
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryParams = if (qIdx >= 0 && qIdx + 1 < rawTarget.length) {
            parseQueryString(rawTarget.substring(qIdx + 1))
        } else {
            emptyMap()
        }

        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val colonIdx = lines[i].indexOf(':')
            if (colonIdx > 0) {
                val key = lines[i].substring(0, colonIdx).trim().lowercase()
                val value = lines[i].substring(colonIdx + 1).trim()
                headers[key] = value
            }
        }

        if (headers.containsKey("transfer-encoding")) return null

        val rawContentLength = headers["content-length"]
        val contentLength = if (rawContentLength == null) {
            0
        } else {
            rawContentLength.toIntOrNull() ?: return null
        }
        if (contentLength < 0 || contentLength > MAX_BODY_BYTES) return null

        val body = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var totalRead = 0
            while (totalRead < contentLength) {
                if (!checkRemainingBudget()) return null
                val count = input.read(buf, totalRead, contentLength - totalRead)
                if (count == -1) break
                totalRead += count
            }
            if (totalRead < contentLength) return null
            String(buf, 0, totalRead, StandardCharsets.UTF_8)
        } else {
            ""
        }

        return HttpRequest(
            method = method,
            path = path,
            queryParams = queryParams,
            headers = headers,
            body = body
        )
    }

    fun parseQueryString(query: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val eqIdx = pair.indexOf('=')
            if (eqIdx > 0) {
                val rawKey = pair.substring(0, eqIdx)
                val rawVal = pair.substring(eqIdx + 1)
                val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
                val value = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
                result[key] = value
            }
        }
        return result
    }

    /**
     * Parses URL-encoded form body (`type=open_url&value=...&newTab=true&token=...`).
     * Using application/x-www-form-urlencoded keeps the server dependency-free and avoids
     * fragile hand-rolled JSON parsing on pure JVM tests.
     */
    fun parseCommand(
        params: Map<String, String>,
        searchEngine: com.tdpham.navitvbrowser.util.SearchEngine = com.tdpham.navitvbrowser.util.SearchEngine.DEFAULT
    ): CompanionCommand? {
        return when (params["type"]?.trim()?.lowercase()) {
            "open_url" -> {
                val rawValue = params["value"]?.trim().orEmpty()
                val sanitized = sanitizeOpenUrlInput(rawValue, searchEngine) ?: return null
                val openInNewTab = params["newTab"].equals("true", ignoreCase = true) || params["newTab"] == "1"
                CompanionCommand.OpenUrl(resolvedUrl = sanitized, openInNewTab = openInNewTab)
            }
            "type_text" -> {
                val rawText = params["value"].orEmpty().take(MAX_TEXT_LENGTH)
                if (rawText.isEmpty()) return null
                val submit = params["submit"].equals("true", ignoreCase = true) || params["submit"] == "1"
                CompanionCommand.TypeText(text = rawText, submit = submit)
            }
            "remote_action" -> {
                val action = ActionType.fromWireName(params["action"]) ?: return null
                CompanionCommand.RemoteAction(action)
            }
            else -> null
        }
    }

    /**
     * Rejects unsafe local/script schemes (`javascript:`, `file:`, `content:`, `data:`)
     * and resolves valid URLs or search queries into a safe browsable `https://` or `http://` URL.
     */
    fun sanitizeOpenUrlInput(
        rawInput: String,
        searchEngine: com.tdpham.navitvbrowser.util.SearchEngine = com.tdpham.navitvbrowser.util.SearchEngine.DEFAULT
    ): String? {
        val trimmed = rawInput.trim().take(MAX_TEXT_LENGTH)
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        val blockedPrefixes = listOf("javascript:", "file:", "content:", "data:", "vbscript:", "intent:", "blob:")
        if (blockedPrefixes.any { lower.startsWith(it) }) return null
        val resolved = UrlUtils.resolveInput(trimmed, searchEngine)
        return if (UrlUtils.isBrowsableUrl(resolved)) resolved else null
    }

    fun escapeHtml(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    fun escapeJson(text: String): String {
        val sb = StringBuilder(text.length + 8)
        for (c in text) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '<' -> sb.append("\\u003c")
                '>' -> sb.append("\\u003e")
                '&' -> sb.append("\\u0026")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else -> if (c.code < 0x20) {
                    sb.append(String.format("\\u%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.toString()
    }

    fun buildJsonResponse(ok: Boolean, message: String, extraFields: Map<String, String> = emptyMap()): String {
        val sb = StringBuilder()
        sb.append("{\"ok\":").append(ok)
        sb.append(",\"message\":\"").append(escapeJson(message)).append("\"")
        extraFields.forEach { (k, v) ->
            sb.append(",\"").append(escapeJson(k)).append("\":\"").append(escapeJson(v)).append("\"")
        }
        sb.append("}")
        return sb.toString()
    }

    data class CompanionStrings(
        val htmlLang: String = "en",
        val defaultTitle: String = "NaviTV Browser",
        val pageTitle: String = "NaviTV Remote Input",
        val heading: String = "NaviTV Phone Input",
        val livePill: String = "Wi-Fi Live",
        val nowLabel: String = "Currently on TV",
        val urlHeading: String = "Send URL or Search to TV",
        val urlHint: String = "Paste any link or type a search query. It opens immediately on your TV.",
        val urlPlaceholder: String = "Enter website URL or search…",
        val openOnTv: String = "Open on TV",
        val openNewTab: String = "Open in New Tab",
        val typeHeading: String = "Type into Active TV Input Box",
        val typeHint: String = "Focus a login, search, or text field on the TV page first, then send text here.",
        val typePlaceholder: String = "Paste email, password, or search text…",
        val pressEnter: String = "Press Enter after typing",
        val sendText: String = "Send Text to Page",
        val controlsHeading: String = "Quick TV Controls",
        val ctrlBack: String = "Back",
        val ctrlRefresh: String = "Refresh",
        val ctrlHome: String = "Home",
        val ctrlScrollUp: String = "Scroll Up",
        val ctrlScrollDown: String = "Scroll Down",
        val ctrlFullscreen: String = "Fullscreen",
        val toastRejected: String = "TV rejected request",
        val toastSent: String = "Sent to TV",
        val toastDisconnected: String = "Disconnected from TV. Re-scan QR code.",
        val toastEnterUrl: String = "Enter a URL or search query first",
        val toastEnterText: String = "Enter text to send first",
        val srvInvalidQr: String = "Invalid or expired QR token.",
        val srvUnauthorized: String = "Unauthorized",
        val srvConnected: String = "Connected",
        val srvInvalidSession: String = "Invalid session token",
        val srvInvalidCommand: String = "Invalid or unsupported command",
        val srvOpenedNewTab: String = "Opened in new TV tab",
        val srvOpenedOnTv: String = "Opened on TV",
        val srvSentText: String = "Sent text to TV page",
        val srvRemoteSent: String = "Remote action sent"
    ) {
        companion object {
            fun fromContext(context: Context): CompanionStrings = CompanionStrings(
                htmlLang = Locale.getDefault().language.ifBlank { "en" },
                defaultTitle = context.getString(R.string.app_name),
                pageTitle = context.getString(R.string.companion_web_page_title),
                heading = context.getString(R.string.companion_web_heading),
                livePill = context.getString(R.string.companion_web_live_pill),
                nowLabel = context.getString(R.string.companion_web_now_label),
                urlHeading = context.getString(R.string.companion_web_url_heading),
                urlHint = context.getString(R.string.companion_web_url_hint),
                urlPlaceholder = context.getString(R.string.companion_web_url_placeholder),
                openOnTv = context.getString(R.string.companion_web_open_on_tv),
                openNewTab = context.getString(R.string.companion_web_open_new_tab),
                typeHeading = context.getString(R.string.companion_web_type_heading),
                typeHint = context.getString(R.string.companion_web_type_hint),
                typePlaceholder = context.getString(R.string.companion_web_type_placeholder),
                pressEnter = context.getString(R.string.companion_web_press_enter),
                sendText = context.getString(R.string.companion_web_send_text),
                controlsHeading = context.getString(R.string.companion_web_controls_heading),
                ctrlBack = context.getString(R.string.nav_back),
                ctrlRefresh = context.getString(R.string.nav_refresh),
                ctrlHome = context.getString(R.string.nav_home),
                ctrlScrollUp = context.getString(R.string.companion_web_ctrl_scroll_up),
                ctrlScrollDown = context.getString(R.string.companion_web_ctrl_scroll_down),
                ctrlFullscreen = context.getString(R.string.nav_fullscreen),
                toastRejected = context.getString(R.string.companion_web_toast_rejected),
                toastSent = context.getString(R.string.companion_web_toast_sent),
                toastDisconnected = context.getString(R.string.companion_web_toast_disconnected),
                toastEnterUrl = context.getString(R.string.companion_web_toast_enter_url),
                toastEnterText = context.getString(R.string.companion_web_toast_enter_text),
                srvInvalidQr = context.getString(R.string.companion_srv_invalid_qr),
                srvUnauthorized = context.getString(R.string.companion_srv_unauthorized),
                srvConnected = context.getString(R.string.companion_srv_connected),
                srvInvalidSession = context.getString(R.string.companion_srv_invalid_session),
                srvInvalidCommand = context.getString(R.string.companion_srv_invalid_command),
                srvOpenedNewTab = context.getString(R.string.companion_srv_opened_new_tab),
                srvOpenedOnTv = context.getString(R.string.companion_srv_opened_on_tv),
                srvSentText = context.getString(R.string.companion_srv_sent_text),
                srvRemoteSent = context.getString(R.string.companion_srv_remote_sent)
            )
        }
    }

    /**
     * Generates a self-contained, mobile-optimized web interface served directly from the TV
     * so any phone on the same Wi-Fi network can send URLs, type into page fields, or control navigation.
     */
    fun buildCompanionHtml(
        token: String,
        currentTitle: String,
        currentUrl: String,
        strings: CompanionStrings = CompanionStrings()
    ): String {
        val safeTitle = escapeHtml(currentTitle.ifBlank { strings.defaultTitle })
        val safeUrl = escapeHtml(currentUrl)
        val safeLang = escapeHtml(strings.htmlLang)
        return """<!DOCTYPE html>
<html lang="$safeLang">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
<title>${escapeHtml(strings.pageTitle)}</title>
<style>
  :root {
    --bg: #090e1a;
    --card: #131c31;
    --border: rgba(255,255,255,0.10);
    --accent: #ffc857;
    --accent-dark: #090e1a;
    --text: #f8fafc;
    --muted: #94a3b8;
    --ok: #34d399;
    --err: #f87171;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    padding: 18px 16px 32px;
    background: radial-gradient(circle at top, #182747 0%, var(--bg) 65%);
    color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
    min-height: 100vh;
  }
  .wrap { max-width: 520px; margin: 0 auto; }
  .header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; }
  .brand { display: flex; align-items: center; gap: 10px; }
  .logo {
    width: 36px; height: 36px; border-radius: 10px;
    background: linear-gradient(135deg, #00e5ff, var(--accent));
    color: var(--accent-dark); font-weight: 900; font-size: 19px;
    display: flex; align-items: center; justify-content: center;
  }
  h1 { margin: 0; font-size: 18px; letter-spacing: -0.2px; }
  .live-pill {
    font-size: 11px; font-weight: 700; padding: 4px 10px; border-radius: 999px;
    background: rgba(52, 211, 153, 0.16); color: var(--ok);
    border: 1px solid rgba(52, 211, 153, 0.35);
  }
  .now-card {
    background: rgba(19, 28, 49, 0.72); border: 1px solid var(--border);
    border-radius: 14px; padding: 12px 14px; margin-bottom: 14px;
  }
  .now-label { font-size: 11px; text-transform: uppercase; letter-spacing: 0.7px; color: var(--muted); }
  .now-title { font-size: 14px; font-weight: 700; margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .now-url { font-size: 12px; color: var(--muted); margin-top: 2px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .card {
    background: var(--card); border: 1px solid var(--border);
    border-radius: 16px; padding: 16px; margin-bottom: 14px;
    box-shadow: 0 8px 24px rgba(0,0,0,0.28);
  }
  .card h2 { margin: 0 0 6px; font-size: 15px; color: var(--accent); }
  .hint { margin: 0 0 12px; font-size: 12.5px; color: var(--muted); line-height: 1.4; }
  input[type="text"], textarea {
    width: 100%; background: #0b1222; color: var(--text);
    border: 1px solid rgba(255,255,255,0.16); border-radius: 12px;
    padding: 12px 14px; font-size: 16px; outline: none;
  }
  input[type="text"]:focus, textarea:focus { border-color: var(--accent); }
  textarea { resize: vertical; min-height: 76px; font-family: inherit; }
  .chips { display: flex; flex-wrap: wrap; gap: 6px; margin: 10px 0 12px; }
  .chip {
    background: rgba(255,255,255,0.07); color: var(--text);
    border: 1px solid var(--border); border-radius: 999px;
    padding: 6px 11px; font-size: 12.5px; font-weight: 600; cursor: pointer;
  }
  .chip:active { background: var(--accent); color: var(--accent-dark); }
  .btn-row { display: flex; gap: 8px; margin-top: 10px; }
  button.primary, button.secondary {
    flex: 1; border: none; border-radius: 12px; padding: 12px 14px;
    font-size: 14px; font-weight: 700; cursor: pointer;
  }
  button.primary { background: var(--accent); color: var(--accent-dark); }
  button.secondary { background: rgba(255,255,255,0.10); color: var(--text); border: 1px solid var(--border); }
  button:active { opacity: 0.82; transform: scale(0.98); }
  .check-row { display: flex; align-items: center; gap: 8px; margin-top: 10px; font-size: 13px; color: var(--muted); }
  .remote-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; }
  .remote-btn {
    background: rgba(255,255,255,0.08); color: var(--text);
    border: 1px solid var(--border); border-radius: 12px;
    padding: 12px 8px; font-size: 13px; font-weight: 600; cursor: pointer;
  }
  .status {
    position: fixed; left: 16px; right: 16px; bottom: 16px; max-width: 488px; margin: 0 auto;
    padding: 12px 16px; border-radius: 12px; font-size: 13.5px; font-weight: 600;
    background: #10261f; color: var(--ok); border: 1px solid rgba(52,211,153,0.4);
    text-align: center; opacity: 0; pointer-events: none; transition: opacity 0.2s ease;
  }
  .status.show { opacity: 1; }
  .status.error { background: #2c1418; color: var(--err); border-color: rgba(248,113,113,0.45); }
</style>
</head>
<body>
<div class="wrap">
  <div class="header">
    <div class="brand">
      <div class="logo">N</div>
      <h1>${escapeHtml(strings.heading)}</h1>
    </div>
    <span class="live-pill">${escapeHtml(strings.livePill)}</span>
  </div>

  <div class="now-card">
    <div class="now-label">${escapeHtml(strings.nowLabel)}</div>
    <div class="now-title" id="tvTitle">$safeTitle</div>
    <div class="now-url" id="tvUrl">$safeUrl</div>
  </div>

  <div class="card">
    <h2>${escapeHtml(strings.urlHeading)}</h2>
    <p class="hint">${escapeHtml(strings.urlHint)}</p>
    <input id="urlField" type="text" inputmode="url" autocomplete="off" autocapitalize="none" placeholder="${escapeHtml(strings.urlPlaceholder)}" />
    <div class="chips">
      <button type="button" class="chip" onclick="appendDomain('.com')">.com</button>
      <button type="button" class="chip" onclick="fillSite('https://www.youtube.com')">YouTube</button>
      <button type="button" class="chip" onclick="fillSite('https://www.google.com')">Google</button>
      <button type="button" class="chip" onclick="fillSite('https://www.reddit.com')">Reddit</button>
      <button type="button" class="chip" onclick="fillSite('https://en.wikipedia.org')">Wikipedia</button>
    </div>
    <div class="btn-row">
      <button type="button" class="primary" onclick="sendUrl(false)">${escapeHtml(strings.openOnTv)}</button>
      <button type="button" class="secondary" onclick="sendUrl(true)">${escapeHtml(strings.openNewTab)}</button>
    </div>
  </div>

  <div class="card">
    <h2>${escapeHtml(strings.typeHeading)}</h2>
    <p class="hint">${escapeHtml(strings.typeHint)}</p>
    <textarea id="textField" placeholder="${escapeHtml(strings.typePlaceholder)}"></textarea>
    <label class="check-row">
      <input type="checkbox" id="submitAfterType" checked />
      ${escapeHtml(strings.pressEnter)}
    </label>
    <div class="btn-row">
      <button type="button" class="primary" onclick="sendText()">${escapeHtml(strings.sendText)}</button>
    </div>
  </div>

  <div class="card">
    <h2>${escapeHtml(strings.controlsHeading)}</h2>
    <div class="remote-grid">
      <button type="button" class="remote-btn" onclick="sendAction('back')">${escapeHtml(strings.ctrlBack)}</button>
      <button type="button" class="remote-btn" onclick="sendAction('refresh')">${escapeHtml(strings.ctrlRefresh)}</button>
      <button type="button" class="remote-btn" onclick="sendAction('home')">${escapeHtml(strings.ctrlHome)}</button>
      <button type="button" class="remote-btn" onclick="sendAction('scroll_up')">${escapeHtml(strings.ctrlScrollUp)}</button>
      <button type="button" class="remote-btn" onclick="sendAction('scroll_down')">${escapeHtml(strings.ctrlScrollDown)}</button>
      <button type="button" class="remote-btn" onclick="sendAction('fullscreen')">${escapeHtml(strings.ctrlFullscreen)}</button>
    </div>
  </div>
</div>

<div class="status" id="statusToast"></div>

<script>
  const TOKEN = "${escapeJson(token)}";
  if (window.history && history.replaceState) {
    try { history.replaceState(null, '', '/'); } catch (e) {}
  }
  const MSG_REJECTED = "${escapeJson(strings.toastRejected)}";
  const MSG_SENT = "${escapeJson(strings.toastSent)}";
  const MSG_DISCONNECTED = "${escapeJson(strings.toastDisconnected)}";
  const MSG_ENTER_URL = "${escapeJson(strings.toastEnterUrl)}";
  const MSG_ENTER_TEXT = "${escapeJson(strings.toastEnterText)}";
  let toastTimer = null;

  function showStatus(msg, isError) {
    const el = document.getElementById('statusToast');
    el.textContent = msg;
    el.className = 'status show' + (isError ? ' error' : '');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { el.className = 'status'; }, 2400);
  }

  function appendDomain(suffix) {
    const input = document.getElementById('urlField');
    input.value = (input.value || '').trim() + suffix;
    input.focus();
  }

  function fillSite(url) {
    document.getElementById('urlField').value = url;
    sendUrl(false);
  }

  async function postCommand(payload) {
    try {
      const form = new URLSearchParams(payload);
      form.set('token', TOKEN);
      const res = await fetch('/api/command', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8',
          'X-Companion-Token': TOKEN
        },
        body: form.toString()
      });
      const data = await res.json();
      if (!res.ok || !data.ok) {
        showStatus(data.message || MSG_REJECTED, true);
      } else {
        showStatus(data.message || MSG_SENT, false);
        setTimeout(refreshStatus, 800);
      }
    } catch (e) {
      showStatus(MSG_DISCONNECTED, true);
    }
  }

  function sendUrl(newTab) {
    const input = document.getElementById('urlField');
    const val = (input.value || '').trim();
    if (!val) {
      showStatus(MSG_ENTER_URL, true);
      return;
    }
    postCommand({ type: 'open_url', value: val, newTab: newTab ? 'true' : 'false' });
    input.value = '';
  }

  function sendText() {
    const field = document.getElementById('textField');
    const val = field.value || '';
    if (!val) {
      showStatus(MSG_ENTER_TEXT, true);
      return;
    }
    const submit = document.getElementById('submitAfterType').checked;
    postCommand({ type: 'type_text', value: val, submit: submit ? 'true' : 'false' });
    field.value = '';
  }

  function sendAction(action) {
    postCommand({ type: 'remote_action', action: action });
  }

  async function refreshStatus() {
    try {
      const res = await fetch('/status', {
        headers: { 'X-Companion-Token': TOKEN }
      });
      if (!res.ok) return;
      const data = await res.json();
      if (data.title) document.getElementById('tvTitle').textContent = data.title;
      if (data.url !== undefined) document.getElementById('tvUrl').textContent = data.url;
    } catch (e) {}
  }

  document.getElementById('urlField').addEventListener('keydown', function(e) {
    if (e.key === 'Enter') {
      e.preventDefault();
      sendUrl(false);
    }
  });
</script>
</body>
</html>"""
    }
}
