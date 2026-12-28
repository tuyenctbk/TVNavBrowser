package com.tdpham.navitvbrowser

import com.tdpham.navitvbrowser.browser.TabListModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiTabManagerUnitTest {

    @Test
    fun testCreateTabs_respectsMaxLimitAndTracksActiveTab() {
        val model = TabListModel(maxTabs = 3, maxWarmWebViews = 2)

        val t1 = model.createTab("https://a.example", "A", nowMs = 100L)
        val t2 = model.createTab("https://b.example", "B", nowMs = 200L)
        val t3 = model.createTab("https://c.example", "C", nowMs = 300L)
        val t4 = model.createTab("https://d.example", "D", nowMs = 400L)

        assertNotNull(t1)
        assertNotNull(t2)
        assertNotNull(t3)
        assertNull("Creating beyond maxTabs should return null", t4)
        assertEquals(3, model.tabCount())
        assertFalse(model.canCreateTab())
        assertEquals(t3!!.id, model.activeTabId)
        assertEquals(2, model.activeIndex())
    }

    @Test
    fun testComputeWarmEvictions_evictsLeastRecentlyUsedBackgroundTabOnly() {
        val model = TabListModel(maxTabs = 6, maxWarmWebViews = 2)

        val t1 = model.createTab("https://one.example", "One", nowMs = 100L)!!
        val t2 = model.createTab("https://two.example", "Two", nowMs = 200L)!!
        val t3 = model.createTab("https://three.example", "Three", nowMs = 300L)!!

        model.markWarmState(t1.id, true)
        model.markWarmState(t2.id, true)
        model.markWarmState(t3.id, true)

        // Touch t1 so t2 becomes the oldest background warm tab while t1 is active
        model.selectTab(t1.id, nowMs = 400L)
        val evictions = model.computeWarmEvictions()

        assertEquals(listOf(t2.id), evictions)
        assertFalse("Active tab must never be evicted", evictions.contains(t1.id))
    }

    @Test
    fun testCloseTab_selectsNeighborAndReplacesLastTabWithHomepage() {
        val model = TabListModel(maxTabs = 4, maxWarmWebViews = 2)

        val t1 = model.createTab("https://one.example", "One", nowMs = 100L)!!
        val t2 = model.createTab("https://two.example", "Two", nowMs = 200L)!!
        val t3 = model.createTab("https://three.example", "Three", nowMs = 300L)!!

        // Active is t3 -> closing t3 activates neighbor t2
        val closeT3 = model.closeTab(t3.id, "file:///android_asset/dashboard.html", "Start Page", nowMs = 400L)!!
        assertFalse(closeT3.replacedLastTab)
        assertEquals(t2.id, closeT3.newActiveId)
        assertEquals(t2.id, model.activeTabId)

        // Closing non-active t1 keeps t2 active
        val closeT1 = model.closeTab(t1.id, "file:///android_asset/dashboard.html", "Start Page", nowMs = 500L)!!
        assertFalse(closeT1.replacedLastTab)
        assertEquals(t2.id, closeT1.newActiveId)

        // Closing the final remaining tab replaces it with a fresh Start Page tab
        val closeLast = model.closeTab(t2.id, "file:///android_asset/dashboard.html", "Start Page", nowMs = 600L)!!
        assertTrue(closeLast.replacedLastTab)
        assertNotEquals(t2.id, closeLast.newActiveId)
        assertEquals(1, model.tabCount())
        assertEquals("file:///android_asset/dashboard.html", model.getActiveTab()?.url)
    }

    @Test
    fun testCloseOtherTabs_andMetadataExport() {
        val model = TabListModel(maxTabs = 6, maxWarmWebViews = 3)
        val t1 = model.createTab("https://one.example", "One", nowMs = 100L)!!
        val t2 = model.createTab("https://two.example", "Two", nowMs = 200L)!!
        val t3 = model.createTab("https://three.example", "Three", nowMs = 300L)!!

        assertTrue(model.updateMetadata(t2.id, url = "https://two.example/news", title = "News"))
        assertEquals(
            listOf("https://one.example", "https://two.example/news", "https://three.example"),
            model.exportUrls()
        )

        val removed = model.closeOtherTabs(t2.id)
        assertEquals(listOf(t1.id, t3.id), removed)
        assertEquals(1, model.tabCount())
        assertEquals(t2.id, model.activeTabId)
    }
}
