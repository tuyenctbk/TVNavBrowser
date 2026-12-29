package com.tdpham.navitvbrowser.browser

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.tdpham.navitvbrowser.util.UrlUtils
import java.util.UUID

/**
 * Pure-Kotlin tab collection model with LRU warm-WebView budgeting so multi-tab state
 * transitions and memory eviction can be verified with fast local JVM unit tests.
 */
class TabListModel(
    val maxTabs: Int = DEFAULT_MAX_TABS,
    val maxWarmWebViews: Int = DEFAULT_MAX_WARM_WEBVIEWS
) {

    companion object {
        const val DEFAULT_MAX_TABS = 6
        const val LOW_RAM_MAX_TABS = 4
        const val DEFAULT_MAX_WARM_WEBVIEWS = 3
        const val LOW_RAM_MAX_WARM_WEBVIEWS = 2
    }

    data class TabRecord(
        val id: String,
        var title: String,
        var url: String,
        var lastAccessedMs: Long,
        var hasWarmWebView: Boolean = false
    )

    data class CloseResult(
        val closedId: String,
        val newActiveId: String,
        val replacedLastTab: Boolean
    )

    private val tabs = mutableListOf<TabRecord>()
    var activeTabId: String? = null
        private set

    fun getTabs(): List<TabRecord> = tabs.toList()

    fun tabCount(): Int = tabs.size

    fun canCreateTab(): Boolean = tabs.size < maxTabs

    fun getActiveTab(): TabRecord? = tabs.firstOrNull { it.id == activeTabId }

    fun getTab(id: String): TabRecord? = tabs.firstOrNull { it.id == id }

    fun createTab(
        url: String,
        title: String,
        nowMs: Long = System.currentTimeMillis(),
        activate: Boolean = true,
        idOverride: String? = null
    ): TabRecord? {
        if (tabs.size >= maxTabs) return null
        val id = idOverride ?: "tab_${UUID.randomUUID().toString().take(8)}"
        val record = TabRecord(
            id = id,
            title = title,
            url = url,
            lastAccessedMs = nowMs,
            hasWarmWebView = false
        )
        tabs.add(record)
        if (activate || activeTabId == null) {
            activeTabId = id
        }
        return record
    }

    fun selectTab(id: String, nowMs: Long = System.currentTimeMillis()): TabRecord? {
        val target = tabs.firstOrNull { it.id == id } ?: return null
        target.lastAccessedMs = nowMs
        activeTabId = target.id
        return target
    }

    fun updateMetadata(id: String, url: String? = null, title: String? = null): Boolean {
        val target = tabs.firstOrNull { it.id == id } ?: return false
        var changed = false
        if (!url.isNullOrBlank() && target.url != url) {
            target.url = url
            changed = true
        }
        if (!title.isNullOrBlank() && target.title != title) {
            target.title = title
            changed = true
        }
        return changed
    }

    fun markWarmState(id: String, warm: Boolean) {
        tabs.firstOrNull { it.id == id }?.hasWarmWebView = warm
    }

    /**
     * Returns IDs of least-recently-used background tabs whose live WebViews should be
     * hibernated to stay within [maxWarmWebViews]. Never evicts the active tab.
     */
    fun computeWarmEvictions(): List<String> {
        val warmTabs = tabs.filter { it.hasWarmWebView }
        val excess = warmTabs.size - maxWarmWebViews
        if (excess <= 0) return emptyList()
        return warmTabs
            .filter { it.id != activeTabId }
            .sortedBy { it.lastAccessedMs }
            .take(excess)
            .map { it.id }
    }

    fun closeTab(
        id: String,
        fallbackUrl: String,
        fallbackTitle: String,
        nowMs: Long = System.currentTimeMillis()
    ): CloseResult? {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return null

        val wasActive = (activeTabId == id)
        tabs.removeAt(index)

        if (tabs.isEmpty()) {
            val fresh = createTab(
                url = fallbackUrl,
                title = fallbackTitle,
                nowMs = nowMs,
                activate = true
            )!!
            return CloseResult(
                closedId = id,
                newActiveId = fresh.id,
                replacedLastTab = true
            )
        }

        if (wasActive) {
            val nextIndex = index.coerceAtMost(tabs.lastIndex)
            val nextActive = tabs[nextIndex]
            nextActive.lastAccessedMs = nowMs
            activeTabId = nextActive.id
        }

        return CloseResult(
            closedId = id,
            newActiveId = activeTabId!!,
            replacedLastTab = false
        )
    }

    fun closeOtherTabs(keepId: String): List<String> {
        if (tabs.none { it.id == keepId }) return emptyList()
        val toRemove = tabs.filter { it.id != keepId }.map { it.id }
        tabs.removeAll { it.id != keepId }
        activeTabId = keepId
        return toRemove
    }

    fun clearAll() {
        tabs.clear()
        activeTabId = null
    }

    fun exportUrls(): ArrayList<String> = ArrayList(tabs.map { it.url })

    fun activeIndex(): Int = tabs.indexOfFirst { it.id == activeTabId }.coerceAtLeast(0)
}

/**
 * Snapshot used by UI controllers (Tab Switcher, toolbar badge) to render open tabs
 * without touching WebView internals.
 */
data class BrowserTabSummary(
    val id: String,
    val title: String,
    val url: String,
    val hostLabel: String,
    val isActive: Boolean,
    val isWarm: Boolean
)

/**
 * Coordinates live and hibernated WebView instances across multiple browser tabs on Android TV.
 * Enforces an LRU warm-WebView pool so low-RAM TV devices stay fast and crash-free while
 * preserving back/forward navigation state across hibernated tabs.
 */
class BrowserTabManager(
    private val context: Context,
    private val webViewHost: FrameLayout,
    private val defaultHomepageProvider: () -> String,
    private val defaultTabTitle: String,
    private val configureWebView: (webView: WebView, tabId: String) -> Unit,
    private val onActiveWebViewChanged: (webView: WebView, record: TabListModel.TabRecord) -> Unit,
    private val onTabsChanged: (tabs: List<BrowserTabSummary>, activeId: String) -> Unit
) {

    private val isLowRamDevice: Boolean =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice ?: false

    val maxTabs: Int = if (isLowRamDevice) TabListModel.LOW_RAM_MAX_TABS else TabListModel.DEFAULT_MAX_TABS
    private val maxWarmWebViews: Int =
        if (isLowRamDevice) TabListModel.LOW_RAM_MAX_WARM_WEBVIEWS else TabListModel.DEFAULT_MAX_WARM_WEBVIEWS

    private val model = TabListModel(maxTabs = maxTabs, maxWarmWebViews = maxWarmWebViews)
    private val liveWebViews = LinkedHashMap<String, WebView>()
    private val savedStates = HashMap<String, Bundle>()

    val activeWebView: WebView
        get() {
            val activeId = model.activeTabId
            val existing = activeId?.let { liveWebViews[it] }
            if (existing != null) return existing
            val activeRecord = model.getActiveTab()
            if (activeRecord != null) {
                val webView = getOrCreateWebView(activeRecord)
                showOnlyWebView(activeRecord.id)
                webView.onResume()
                evictExcessWarmTabs()
                onActiveWebViewChanged(webView, activeRecord)
                return webView
            }
            // Guarantee an active tab always exists
            val fallback = openNewTab(defaultHomepageProvider(), activate = true)
            return liveWebViews[fallback?.id] ?: liveWebViews.values.first()
        }

    val activeTabId: String?
        get() = model.activeTabId

    fun tabCount(): Int = model.tabCount()

    fun canCreateTab(): Boolean = model.canCreateTab()

    fun getTabSummaries(): List<BrowserTabSummary> {
        val active = model.activeTabId
        return model.getTabs().map { record ->
            val host = UrlUtils.hostOf(record.url).ifBlank {
                if (record.url.startsWith("file:///android_asset/")) defaultTabTitle else record.url
            }
            BrowserTabSummary(
                id = record.id,
                title = record.title.ifBlank { host.ifBlank { defaultTabTitle } },
                url = record.url,
                hostLabel = host,
                isActive = record.id == active,
                isWarm = record.hasWarmWebView
            )
        }
    }

    /**
     * Opens a new tab pointing to [initialUrl]. Returns null when [maxTabs] has been reached.
     */
    fun openNewTab(
        initialUrl: String,
        title: String = defaultTabTitle,
        activate: Boolean = true
    ): TabListModel.TabRecord? {
        val previousActiveId = model.activeTabId
        val record = model.createTab(
            url = initialUrl,
            title = title,
            activate = activate
        ) ?: return null

        val becameActive = activate || previousActiveId == null
        if (becameActive) {
            pauseBackgroundTab(previousActiveId)
            val webView = getOrCreateWebView(record)
            showOnlyWebView(record.id)
            webView.onResume()
            evictExcessWarmTabs()
            onActiveWebViewChanged(webView, record)
        }

        notifyTabsChanged()
        return record
    }

    /**
     * Restores a saved list of tab URLs from [onSaveInstanceState] while creating only the
     * active tab's WebView eagerly (all other tabs remain lightweight until selected).
     */
    fun restoreTabs(urls: List<String>, activeIndex: Int) {
        val entries = urls
            .filter { it.isNotBlank() }
            .map { url ->
                val label = UrlUtils.hostOf(url).ifBlank { defaultTabTitle }
                TabSessionSerializer.SavedTabEntry(url = url, title = label)
            }
        restoreTabEntries(entries, activeIndex)
    }

    /**
     * Restores persisted tabs (URL + title) across cold app restarts while only hydrating the
     * active tab's WebView eagerly.
     */
    fun restoreTabEntries(entries: List<TabSessionSerializer.SavedTabEntry>, activeIndex: Int) {
        val valid = entries.filter { it.url.isNotBlank() }.take(maxTabs)
        if (valid.isEmpty()) {
            openNewTab(defaultHomepageProvider(), activate = true)
            return
        }
        val clampedActive = activeIndex.coerceIn(0, valid.lastIndex)
        valid.forEachIndexed { idx, entry ->
            val label = entry.title.ifBlank { UrlUtils.hostOf(entry.url).ifBlank { defaultTabTitle } }
            model.createTab(url = entry.url, title = label, activate = (idx == clampedActive))
        }
        val active = model.getActiveTab() ?: return
        val webView = getOrCreateWebView(active)
        showOnlyWebView(active.id)
        webView.onResume()
        onActiveWebViewChanged(webView, active)
        notifyTabsChanged()
    }

    fun exportSessionEntries(): List<TabSessionSerializer.SavedTabEntry> {
        return model.getTabs().map { record ->
            TabSessionSerializer.SavedTabEntry(url = record.url, title = record.title)
        }
    }

    fun switchToTab(tabId: String): Boolean {
        val currentActiveId = model.activeTabId
        if (currentActiveId == tabId) {
            val active = model.getActiveTab() ?: return false
            val wasWarm = liveWebViews.containsKey(active.id)
            val wv = getOrCreateWebView(active)
            showOnlyWebView(active.id)
            wv.onResume()
            if (!wasWarm) {
                evictExcessWarmTabs()
                onActiveWebViewChanged(wv, active)
                notifyTabsChanged()
            }
            return true
        }

        val target = model.selectTab(tabId) ?: return false
        pauseBackgroundTab(currentActiveId)

        val webView = getOrCreateWebView(target)
        showOnlyWebView(target.id)
        webView.onResume()
        evictExcessWarmTabs()

        onActiveWebViewChanged(webView, target)
        notifyTabsChanged()
        return true
    }

    fun closeTab(tabId: String): Boolean {
        val prevActiveId = model.activeTabId
        val result = model.closeTab(
            id = tabId,
            fallbackUrl = defaultHomepageProvider(),
            fallbackTitle = defaultTabTitle
        ) ?: return false

        destroyTabWebView(result.closedId)
        savedStates.remove(result.closedId)

        if (prevActiveId == result.closedId || result.replacedLastTab) {
            val nextActive = model.getActiveTab() ?: return false
            val webView = getOrCreateWebView(nextActive)
            showOnlyWebView(nextActive.id)
            webView.onResume()
            onActiveWebViewChanged(webView, nextActive)
        }

        notifyTabsChanged()
        return true
    }

    fun closeOtherTabs(keepId: String = model.activeTabId.orEmpty()): Int {
        if (keepId.isBlank()) return 0
        val previousActiveId = model.activeTabId
        val removedIds = model.closeOtherTabs(keepId)
        removedIds.forEach { id ->
            destroyTabWebView(id)
            savedStates.remove(id)
        }
        val needsHydration = removedIds.isNotEmpty() || liveWebViews[keepId] == null || previousActiveId != keepId
        if (needsHydration && (previousActiveId != keepId || liveWebViews[keepId] == null)) {
            model.getActiveTab()?.let { kept ->
                val webView = getOrCreateWebView(kept)
                showOnlyWebView(kept.id)
                webView.onResume()
                onActiveWebViewChanged(webView, kept)
            }
        }
        if (removedIds.isNotEmpty()) {
            notifyTabsChanged()
        }
        return removedIds.size
    }

    fun updateTabMetadata(tabId: String, url: String? = null, title: String? = null) {
        if (model.updateMetadata(tabId, url = url, title = title)) {
            notifyTabsChanged()
        }
    }

    fun isTabActive(tabId: String): Boolean = model.activeTabId == tabId

    fun exportUrls(): ArrayList<String> = model.exportUrls()

    fun activeIndex(): Int = model.activeIndex()

    fun forEachLiveWebView(action: (tabId: String, webView: WebView) -> Unit) {
        liveWebViews.forEach { (id, wv) -> action(id, wv) }
    }

    /**
     * Hibernates all non-active live WebViews immediately under system memory pressure
     * while preserving their URL and back/forward state.
     */
    fun evictAllBackgroundWebViews(): Int {
        val activeId = model.activeTabId
        val backgroundIds = liveWebViews.keys.filter { it != activeId }
        backgroundIds.forEach { hibernateTab(it) }
        if (backgroundIds.isNotEmpty()) {
            notifyTabsChanged()
        }
        return backgroundIds.size
    }

    fun onPause() {
        model.activeTabId?.let { liveWebViews[it]?.onPause() }
    }

    fun onResume() {
        model.activeTabId?.let { liveWebViews[it]?.onResume() }
    }

    fun getLiveWebViews(): List<WebView> = liveWebViews.values.toList()

    /**
     * Destroys all live WebViews and resets tab records so Private Mode entry/exit starts
     * with a completely clean tab state without leaking previous WebView instances.
     */
    fun resetAllTabs() {
        destroyAll()
        model.clearAll()
    }

    fun destroyAll() {
        val ids = liveWebViews.keys.toList()
        ids.forEach { destroyTabWebView(it) }
        liveWebViews.clear()
        savedStates.clear()
    }

    private fun getOrCreateWebView(record: TabListModel.TabRecord): WebView {
        liveWebViews[record.id]?.let { return it }

        val webView = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFocusable = true
            isFocusableInTouchMode = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
            }
            nextFocusUpId = com.tdpham.navitvbrowser.R.id.urlInput
        }

        webViewHost.addView(webView)
        liveWebViews[record.id] = webView
        model.markWarmState(record.id, true)
        configureWebView(webView, record.id)

        val saved = savedStates.remove(record.id)
        val restored = if (saved != null) {
            runCatching { (webView.restoreState(saved)?.size ?: 0) > 0 }.getOrDefault(false)
        } else {
            false
        }

        if (!restored && record.url.isNotBlank()) {
            webView.loadUrl(record.url)
        }

        return webView
    }

    private fun showOnlyWebView(activeId: String) {
        liveWebViews.forEach { (id, wv) ->
            wv.visibility = if (id == activeId) View.VISIBLE else View.GONE
        }
    }

    private fun pauseBackgroundTab(tabId: String?) {
        if (tabId == null) return
        liveWebViews[tabId]?.let { wv ->
            wv.onPause()
            wv.visibility = View.GONE
        }
    }

    private fun evictExcessWarmTabs() {
        val evictions = model.computeWarmEvictions()
        evictions.forEach { hibernateTab(it) }
    }

    private fun hibernateTab(tabId: String) {
        val webView = liveWebViews[tabId] ?: return
        val bundle = Bundle()
        val savedList = runCatching { webView.saveState(bundle) }.getOrNull()
        if (savedList != null && savedList.size > 0 && !bundle.isEmpty) {
            savedStates[tabId] = bundle
        }
        destroyTabWebView(tabId)
        model.markWarmState(tabId, false)
    }

    private fun destroyTabWebView(tabId: String) {
        val webView = liveWebViews.remove(tabId) ?: return
        try {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.removeJavascriptInterface("AndroidApp")
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.removeAllViews()
            webView.destroy()
        } catch (_: Exception) {
        }
    }

    private fun notifyTabsChanged() {
        val active = model.activeTabId ?: return
        onTabsChanged(getTabSummaries(), active)
    }
}
