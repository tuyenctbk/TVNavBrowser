package com.tdpham.navitvbrowser.browser

import com.tdpham.navitvbrowser.util.UrlUtils

/**
 * Pure-Kotlin builder that transforms user bookmarks and recent browsing history into a
 * compact, deduplicated, XSS-safe JSON payload for the Smart Start Page (`dashboard.html`).
 */
object DashboardPersonalizer {

    data class ShortcutEntry(
        val title: String,
        val url: String,
        val host: String,
        val monogram: String,
        val colorHex: String
    )

    private val paletteHex = listOf(
        "#38bdf8", // sky
        "#fbbf24", // amber
        "#34d399", // emerald
        "#a78bfa", // violet
        "#f472b6", // pink
        "#fb923c", // orange
        "#2dd4bf", // teal
        "#60a5fa"  // blue
    )

    fun buildBookmarksShortcuts(
        rawBookmarks: List<Pair<String, String>>,
        maxItems: Int = 8
    ): List<ShortcutEntry> {
        val seenUrls = HashSet<String>()
        val result = mutableListOf<ShortcutEntry>()
        for ((title, url) in rawBookmarks) {
            if (result.size >= maxItems) break
            val cleanUrl = url.trim()
            if (!isExternalWebUrl(cleanUrl)) continue
            val normalizedKey = normalizeDedupUrl(cleanUrl)
            if (!seenUrls.add(normalizedKey)) continue
            result.add(toShortcut(title, cleanUrl))
        }
        return result
    }

    fun buildRecentShortcuts(
        rawHistory: List<Pair<String, String>>,
        excludeUrls: Set<String> = emptySet(),
        maxItems: Int = 8
    ): List<ShortcutEntry> {
        val excludedNormalized = excludeUrls.map { normalizeDedupUrl(it) }.toHashSet()
        val seenHosts = HashSet<String>()
        val result = mutableListOf<ShortcutEntry>()
        for ((title, url) in rawHistory) {
            if (result.size >= maxItems) break
            val cleanUrl = url.trim()
            if (!isExternalWebUrl(cleanUrl)) continue
            val normalizedKey = normalizeDedupUrl(cleanUrl)
            if (normalizedKey in excludedNormalized) continue
            val host = cleanHostLabel(UrlUtils.hostOf(cleanUrl))
            if (host.isEmpty() || !seenHosts.add(host)) continue
            result.add(toShortcut(title, cleanUrl))
        }
        return result
    }

    fun buildPersonalDashboardJson(
        rawBookmarks: List<Pair<String, String>>,
        rawHistory: List<Pair<String, String>>,
        isPhoneCompanionLive: Boolean,
        maxBookmarks: Int = 8,
        maxRecents: Int = 8,
        isPrivateMode: Boolean = false
    ): String {
        val bookmarks = buildBookmarksShortcuts(rawBookmarks, maxBookmarks)
        val bookmarkUrlSet = bookmarks.map { it.url }.toSet()
        val recents = if (isPrivateMode) {
            emptyList()
        } else {
            buildRecentShortcuts(rawHistory, excludeUrls = bookmarkUrlSet, maxItems = maxRecents)
        }

        val sb = StringBuilder(512)
        sb.append("{\"phoneLive\":").append(isPhoneCompanionLive)
        sb.append(",\"privateMode\":").append(isPrivateMode)
        sb.append(",\"bookmarks\":")
        appendShortcutArray(sb, bookmarks)
        sb.append(",\"recents\":")
        appendShortcutArray(sb, recents)
        sb.append("}")
        return sb.toString()
    }

    fun buildLabelsJson(labels: Map<String, String>): String {
        val sb = StringBuilder(256)
        sb.append("{")
        var first = true
        labels.forEach { (k, v) ->
            if (!first) sb.append(',')
            first = false
            sb.append('"').append(escapeJson(k)).append("\":\"").append(escapeJson(v)).append('"')
        }
        sb.append("}")
        return sb.toString()
    }

    private fun toShortcut(rawTitle: String, cleanUrl: String): ShortcutEntry {
        val host = cleanHostLabel(UrlUtils.hostOf(cleanUrl))
        val displayTitle = rawTitle.trim().ifBlank { host.ifBlank { cleanUrl } }.take(60)
        val monogramSource = host.ifBlank { displayTitle }
        val monogram = monogramSource.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "W"
        val colorIdx = (host.hashCode() and 0x7fffffff) % paletteHex.size
        return ShortcutEntry(
            title = displayTitle,
            url = cleanUrl,
            host = host,
            monogram = monogram,
            colorHex = paletteHex[colorIdx]
        )
    }

    private fun isExternalWebUrl(url: String): Boolean {
        if (!UrlUtils.isBrowsableUrl(url)) return false
        val lower = url.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    private fun cleanHostLabel(rawHost: String): String {
        val lower = rawHost.trim().lowercase()
        return if (lower.startsWith("www.")) lower.removePrefix("www.") else lower
    }

    private fun normalizeDedupUrl(url: String): String {
        return url.trim().lowercase().trimEnd('/')
    }

    private fun appendShortcutArray(sb: StringBuilder, items: List<ShortcutEntry>) {
        sb.append('[')
        items.forEachIndexed { idx, item ->
            if (idx > 0) sb.append(',')
            sb.append("{\"title\":\"").append(escapeJson(item.title))
                .append("\",\"url\":\"").append(escapeJson(item.url))
                .append("\",\"host\":\"").append(escapeJson(item.host))
                .append("\",\"monogram\":\"").append(escapeJson(item.monogram))
                .append("\",\"color\":\"").append(escapeJson(item.colorHex))
                .append("\"}")
        }
        sb.append(']')
    }

    private fun escapeJson(text: String): String {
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
                else -> if (c.code < 0x20) {
                    sb.append(String.format("\\u%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.toString()
    }
}
