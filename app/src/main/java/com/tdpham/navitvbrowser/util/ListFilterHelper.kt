package com.tdpham.navitvbrowser.util

/**
 * Pure-Kotlin filtering helper shared by Bookmarks and History search bars.
 */
object ListFilterHelper {
    fun matchesQuery(title: String, url: String, rawQuery: String): Boolean {
        val tokens = rawQuery.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val haystackTitle = title.lowercase()
        val haystackUrl = url.lowercase()
        return tokens.all { token ->
            haystackTitle.contains(token) || haystackUrl.contains(token)
        }
    }

    fun <T> filterItems(
        items: List<T>,
        rawQuery: String,
        titleSelector: (T) -> String,
        urlSelector: (T) -> String
    ): List<T> {
        if (rawQuery.isBlank()) return items
        return items.filter { item ->
            matchesQuery(titleSelector(item), urlSelector(item), rawQuery)
        }
    }
}
