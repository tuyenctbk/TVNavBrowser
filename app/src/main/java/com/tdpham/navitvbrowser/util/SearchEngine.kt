package com.tdpham.navitvbrowser.util

import java.net.URLEncoder

/**
 * Supported default web search engines selectable by the user for the URL bar,
 * voice search, and Phone-to-TV Companion queries.
 */
enum class SearchEngine(
    val id: String,
    val displayName: String,
    val searchUrlPrefix: String,
    val homeUrl: String
) {
    GOOGLE(
        id = "google",
        displayName = "Google",
        searchUrlPrefix = "https://www.google.com/search?q=",
        homeUrl = "https://www.google.com"
    ),
    DUCKDUCKGO(
        id = "duckduckgo",
        displayName = "DuckDuckGo",
        searchUrlPrefix = "https://duckduckgo.com/?q=",
        homeUrl = "https://duckduckgo.com"
    ),
    BING(
        id = "bing",
        displayName = "Bing",
        searchUrlPrefix = "https://www.bing.com/search?q=",
        homeUrl = "https://www.bing.com"
    ),
    BRAVE(
        id = "brave",
        displayName = "Brave Search",
        searchUrlPrefix = "https://search.brave.com/search?q=",
        homeUrl = "https://search.brave.com"
    ),
    YOUTUBE(
        id = "youtube",
        displayName = "YouTube",
        searchUrlPrefix = "https://www.youtube.com/results?search_query=",
        homeUrl = "https://www.youtube.com"
    );

    fun buildSearchUrl(query: String): String {
        return searchUrlPrefix + URLEncoder.encode(query.trim(), "UTF-8")
    }

    companion object {
        val DEFAULT: SearchEngine = GOOGLE

        fun fromId(id: String?): SearchEngine {
            val normalized = id?.trim()?.lowercase() ?: return DEFAULT
            return entries.firstOrNull { it.id == normalized } ?: DEFAULT
        }
    }
}
