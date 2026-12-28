package com.tdpham.navitvbrowser

import com.tdpham.navitvbrowser.ui.ReaderTextFormatter
import com.tdpham.navitvbrowser.util.ListFilterHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderAndFilterTest {

    private data class SampleSite(val title: String, val url: String)

    @Test
    fun normalizeParagraphs_handlesBlankLinesCrlfAndWhitespace() {
        val raw = "  First   paragraph  \r\n\r\n   \n  Second\t\tline  \rThird   line  \n\n\n"
        val result = ReaderTextFormatter.normalizeParagraphs(raw)
        assertEquals("First paragraph\n\nSecond line\n\nThird line", result)
        assertEquals("", ReaderTextFormatter.normalizeParagraphs("   \r\n\t  "))
    }

    @Test
    fun countWordsAndEstimateReadingMinutes_coverZeroShortAndMultiMinute() {
        assertEquals(0, ReaderTextFormatter.countWords(""))
        assertEquals(0, ReaderTextFormatter.countWords("   \n\t  "))
        assertEquals(0, ReaderTextFormatter.estimateReadingMinutes("   "))

        assertEquals(4, ReaderTextFormatter.countWords("Hello Android TV world"))
        assertEquals(1, ReaderTextFormatter.estimateReadingMinutes("Hello Android TV world"))

        val longArticle = List(450) { "word" }.joinToString(" ")
        assertEquals(450, ReaderTextFormatter.countWords(longArticle))
        assertEquals(3, ReaderTextFormatter.estimateReadingMinutes(longArticle))
    }

    @Test
    fun clampFontSp_boundsBelowInRangeAndAboveLimits() {
        assertEquals(
            ReaderTextFormatter.MIN_FONT_SP,
            ReaderTextFormatter.clampFontSp(8f),
            0.001f
        )
        assertEquals(
            22f,
            ReaderTextFormatter.clampFontSp(22f),
            0.001f
        )
        assertEquals(
            ReaderTextFormatter.MAX_FONT_SP,
            ReaderTextFormatter.clampFontSp(48f),
            0.001f
        )
    }

    @Test
    fun listFilter_blankQueryReturnsAllAndMultiTokenMatchesTitleAndUrl() {
        val items = listOf(
            SampleSite("Android TV Docs", "https://developer.android.com/tv"),
            SampleSite("Kotlin News", "https://blog.jetbrains.com/kotlin"),
            SampleSite("Weather Radar", "https://example.org/weather/today")
        )

        assertEquals(items, ListFilterHelper.filterItems(items, "", { it.title }, { it.url }))
        assertEquals(items, ListFilterHelper.filterItems(items, "   ", { it.title }, { it.url }))

        assertTrue(ListFilterHelper.matchesQuery("Android TV Docs", "https://developer.android.com/tv", "TV developer"))
        assertFalse(ListFilterHelper.matchesQuery("Android TV Docs", "https://developer.android.com/tv", "tv jetbrains"))

        val filtered = ListFilterHelper.filterItems(items, "KOTLIN blog", { it.title }, { it.url })
        assertEquals(listOf(items[1]), filtered)

        val empty = ListFilterHelper.filterItems(items, "nonexistent query", { it.title }, { it.url })
        assertTrue(empty.isEmpty())
    }
}
