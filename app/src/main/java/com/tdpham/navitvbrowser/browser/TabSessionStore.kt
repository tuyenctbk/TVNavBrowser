package com.tdpham.navitvbrowser.browser

import android.content.Context
import com.tdpham.navitvbrowser.util.AppPreferences
import com.tdpham.navitvbrowser.util.UrlUtils

/**
 * Pure-Kotlin serializer/deserializer for persistent multi-tab browsing sessions.
 * Uses a compact, escaping-safe line-delimited format so it works identically in Android
 * and pure JVM unit tests without org.json stub issues.
 */
object TabSessionSerializer {

    data class SavedTabEntry(
        val url: String,
        val title: String
    )

    data class SavedTabSession(
        val tabs: List<SavedTabEntry>,
        val activeIndex: Int,
        val savedAtMs: Long
    )

    private const val FORMAT_VERSION = "v1"
    private const val MAX_TITLE_LENGTH = 160
    private const val MAX_URL_LENGTH = 2048

    fun isPersistableTabUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return false
        if (trimmed == AppPreferences.DASHBOARD_ASSET_URL) return true
        return UrlUtils.isBrowsableUrl(trimmed)
    }

    fun serialize(
        tabs: List<SavedTabEntry>,
        activeIndex: Int,
        maxTabs: Int = TabListModel.DEFAULT_MAX_TABS,
        savedAtMs: Long = System.currentTimeMillis()
    ): String {
        val limit = maxTabs.coerceAtLeast(1)
        val sanitized = mutableListOf<SavedTabEntry>()
        var remappedActive = -1
        for (idx in tabs.indices) {
            if (sanitized.size >= limit) break
            val entry = tabs[idx]
            val cleanUrl = entry.url.trim()
            if (!isPersistableTabUrl(cleanUrl)) continue
            if (idx == activeIndex) {
                remappedActive = sanitized.size
            }
            val cleanTitle = entry.title.trim().take(MAX_TITLE_LENGTH)
            sanitized.add(SavedTabEntry(url = cleanUrl, title = cleanTitle))
        }

        if (sanitized.isEmpty()) return ""

        val clampedIndex = if (remappedActive >= 0) {
            remappedActive
        } else {
            var retainedBefore = 0
            for (idx in 0 until activeIndex.coerceAtMost(tabs.size)) {
                if (isPersistableTabUrl(tabs[idx].url.trim())) retainedBefore++
            }
            retainedBefore.coerceIn(0, sanitized.lastIndex)
        }
        val sb = StringBuilder()
        sb.append(FORMAT_VERSION).append('|').append(clampedIndex).append('|').append(savedAtMs)
        sanitized.forEach { tab ->
            sb.append('\n')
                .append(encodeField(tab.url))
                .append('\t')
                .append(encodeField(tab.title))
        }
        return sb.toString()
    }

    fun deserialize(
        raw: String?,
        maxTabs: Int = TabListModel.DEFAULT_MAX_TABS
    ): SavedTabSession? {
        if (raw.isNullOrBlank()) return null
        val lines = raw.split('\n')
        if (lines.size < 2) return null

        val headerParts = lines[0].split('|')
        if (headerParts.size < 3 || headerParts[0] != FORMAT_VERSION) return null

        val parsedActive = headerParts[1].toIntOrNull() ?: 0
        val parsedSavedAt = headerParts[2].toLongOrNull() ?: 0L

        val limit = maxTabs.coerceAtLeast(1)
        val restored = mutableListOf<SavedTabEntry>()
        var nonBlankEntryIdx = 0
        var remappedActive = -1
        var retainedBefore = 0
        for (i in 1 until lines.size) {
            if (restored.size >= limit) break
            val line = lines[i]
            if (line.isBlank()) continue
            val currentIdx = nonBlankEntryIdx
            nonBlankEntryIdx++
            val tabIdx = line.indexOf('\t')
            val rawUrl = if (tabIdx >= 0) line.substring(0, tabIdx) else line
            val rawTitle = if (tabIdx >= 0) line.substring(tabIdx + 1) else ""
            val decodedUrl = decodeField(rawUrl).trim()
            if (!isPersistableTabUrl(decodedUrl)) continue
            if (currentIdx == parsedActive) {
                remappedActive = restored.size
            } else if (currentIdx < parsedActive) {
                retainedBefore++
            }
            val decodedTitle = decodeField(rawTitle).trim().take(MAX_TITLE_LENGTH)
            restored.add(SavedTabEntry(url = decodedUrl, title = decodedTitle))
        }

        if (restored.isEmpty()) return null
        val finalActive = if (remappedActive >= 0) {
            remappedActive
        } else {
            retainedBefore.coerceIn(0, restored.lastIndex)
        }
        return SavedTabSession(
            tabs = restored,
            activeIndex = finalActive,
            savedAtMs = parsedSavedAt
        )
    }

    private fun encodeField(input: String): String {
        val sb = StringBuilder(input.length)
        for (c in input) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun decodeField(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '\\' && i + 1 < input.length) {
                when (input[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(input[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i += 1
            }
        }
        return sb.toString()
    }
}

/**
 * SharedPreferences-backed persistence store for restoring open browser tabs across app restarts.
 */
object TabSessionStore {

    private const val PREFS_NAME = "tvnav_tab_session"
    private const val KEY_SAVED_SESSION = "saved_tabs_v1"

    fun save(
        context: Context,
        tabs: List<TabSessionSerializer.SavedTabEntry>,
        activeIndex: Int,
        maxTabs: Int = TabListModel.DEFAULT_MAX_TABS
    ) {
        if (!AppPreferences.isRestoreTabsOnStartupEnabled(context)) {
            clear(context)
            return
        }
        val payload = TabSessionSerializer.serialize(
            tabs = tabs,
            activeIndex = activeIndex,
            maxTabs = maxTabs
        )
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (payload.isEmpty()) {
            prefs.edit().remove(KEY_SAVED_SESSION).apply()
        } else {
            prefs.edit().putString(KEY_SAVED_SESSION, payload).apply()
        }
    }

    fun load(
        context: Context,
        maxTabs: Int = TabListModel.DEFAULT_MAX_TABS
    ): TabSessionSerializer.SavedTabSession? {
        if (!AppPreferences.isRestoreTabsOnStartupEnabled(context)) return null
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SAVED_SESSION, null)
        return TabSessionSerializer.deserialize(raw, maxTabs = maxTabs)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SAVED_SESSION)
            .apply()
    }
}
