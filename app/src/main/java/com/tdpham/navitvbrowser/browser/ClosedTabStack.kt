package com.tdpham.navitvbrowser.browser

/**
 * Pure-Kotlin bounded LIFO stack storing recently closed non-private web tabs
 * so users on Android TV remotes can undo accidental tab closes quickly.
 */
class ClosedTabStack(
    val maxSize: Int = DEFAULT_MAX_SIZE
) {
    init {
        require(maxSize >= 1) { "maxSize must be >= 1" }
    }

    companion object {
        const val DEFAULT_MAX_SIZE = 10
        private const val DASHBOARD_ASSET_PREFIX = "file:///android_asset/"
    }

    data class ClosedTabEntry(
        val title: String,
        val url: String,
        val closedAtMs: Long
    )

    private val entries = ArrayDeque<ClosedTabEntry>()

    fun push(
        url: String?,
        title: String?,
        isPrivate: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (isPrivate) return false
        val cleanUrl = url?.trim().orEmpty()
        if (!isRestorableUrl(cleanUrl)) return false
        if (entries.lastOrNull()?.url == cleanUrl) return false

        val cleanTitle = title?.trim().orEmpty().ifEmpty { cleanUrl }
        while (entries.size >= maxSize) {
            entries.removeFirst()
        }
        entries.addLast(ClosedTabEntry(title = cleanTitle, url = cleanUrl, closedAtMs = nowMs))
        return true
    }

    fun pop(): ClosedTabEntry? = if (entries.isEmpty()) null else entries.removeLast()

    fun peek(): ClosedTabEntry? = entries.lastOrNull()

    fun size(): Int = entries.size

    fun isEmpty(): Boolean = entries.isEmpty()

    fun clear() {
        entries.clear()
    }

    private fun isRestorableUrl(url: String): Boolean {
        if (url.isBlank()) return false
        if (url.equals("about:blank", ignoreCase = true)) return false
        if (url.startsWith(DASHBOARD_ASSET_PREFIX, ignoreCase = true)) return false
        return url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
    }
}
