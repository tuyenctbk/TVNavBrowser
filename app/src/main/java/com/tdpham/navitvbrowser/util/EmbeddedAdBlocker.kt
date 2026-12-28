package com.tdpham.navitvbrowser.util

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Blocks embedded website ads via network filtering and DOM cleanup.
 */
object EmbeddedAdBlocker {

    private val blockedHostSuffixes = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com",
        "adservice.google.com",
        "adnxs.com",
        "adsafeprotected.com",
        "amazon-adsystem.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "media.net",
        "advertising.com",
        "moatads.com",
        "imrworldwide.com",
        "adsrvr.org",
        "2mdn.net",
        "adform.net",
        "smartadserver.com",
        "lijit.com",
        "casalemedia.com",
        "bidswitch.net",
        "adroll.com",
        "quantserve.com",
        "zergnet.com",
        "spotxchange.com",
        "adition.com",
        "contextweb.com",
        "sharethrough.com",
        "teads.tv",
        "exoclick.com",
        "popads.net",
        "propellerads.com",
        "mgid.com",
        "revcontent.com",
        "yieldmo.com",
        "serving-sys.com",
        "adcolony.com",
        "unityads.unity3d.com",
        "applovin.com",
        "chartboost.com",
        "facebook.net",
        "scorecardresearch.com"
    )

    private val blockedHostKeywords = setOf(
        "adserver",
        "adservice",
        "adtech",
        "advert",
        "banner-ads",
        "tracking",
        "tracker",
        "analytics",
        "metrics."
    )

    private val blockedPathKeywords = setOf(
        "/ads/",
        "/ad/",
        "/ads?",
        "/ad?",
        "/advert",
        "/tracking",
        "adsystem",
        "adservice",
        "pagead",
        "show_ads"
    )

    @Volatile
    private var customRulesSet: Set<String> = emptySet()

    @Volatile
    private var allowedHostsSet: Set<String> = emptySet()

    private val blockedCountsByTab = ConcurrentHashMap<String, AtomicInteger>()

    fun updateCustomRules(rules: Set<String>) {
        customRulesSet = rules.map { it.lowercase().trim() }.filter { it.length >= 3 }.toSet()
    }

    fun normalizeHost(rawHost: String?): String {
        val trimmed = rawHost?.trim()?.lowercase().orEmpty()
        if (trimmed.isEmpty()) return ""
        val withoutScheme = if (trimmed.contains("://")) {
            trimmed.substringAfter("://")
        } else {
            trimmed
        }
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostOnly = authority.substringAfterLast('@').substringBefore(':').trim('.')
        return if (hostOnly.startsWith("www.")) hostOnly.removePrefix("www.") else hostOnly
    }

    fun updateAllowedHosts(hosts: Set<String>) {
        allowedHostsSet = hosts.map { normalizeHost(it) }.filter { it.isNotEmpty() }.toSet()
    }

    fun isHostAllowlisted(pageHost: String?): Boolean {
        val clean = normalizeHost(pageHost)
        if (clean.isEmpty()) return false
        return matchesHostSuffix(clean, allowedHostsSet)
    }

    fun resetBlockedCount(tabId: String) {
        blockedCountsByTab[tabId]?.set(0) ?: blockedCountsByTab.put(tabId, AtomicInteger(0))
    }

    fun incrementBlockedCount(tabId: String): Int {
        return blockedCountsByTab.computeIfAbsent(tabId) { AtomicInteger(0) }.incrementAndGet()
    }

    fun getBlockedCount(tabId: String): Int {
        return blockedCountsByTab[tabId]?.get() ?: 0
    }

    fun clearTab(tabId: String) {
        blockedCountsByTab.remove(tabId)
    }

    fun shouldBlockRequest(request: WebResourceRequest): Boolean {
        return shouldBlockRequestForHost(pageHost = null, request = request)
    }

    fun shouldBlockRequestForHost(pageHost: String?, request: WebResourceRequest): Boolean {
        val urlStr = request.url.toString()
        if (urlStr.startsWith("file:///android_asset/")) return false
        if (isHostAllowlisted(pageHost)) return false
        if (!request.isForMainFrame) {
            return shouldBlockUrl(urlStr)
        }
        return false
    }

    fun shouldBlockUrl(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase()
        if (scheme == "file" || scheme == "about" || scheme == "data" || scheme == "blob") return false
        val host = uri.host?.lowercase() ?: return false
        val urlLower = url.lowercase()

        // 0. User-defined custom rules (supports both host suffixes and substring keywords)
        if (customRulesSet.isNotEmpty()) {
            if (matchesHostSuffix(host, customRulesSet)) return true
            if (customRulesSet.any { urlLower.contains(it) || host.contains(it) }) return true
        }

        // 1. Fast Set-lookup for host suffix match (both dynamic & static lists)
        if (isHostBlocked(host)) {
            return true
        }

        // 2. Cheap prefix/contains checks on host
        if (host.startsWith("ads.") || host.contains(".ads.")) {
            return true
        }

        // 3. Keyword searches on host
        if (blockedHostKeywords.any { host.contains(it) }) {
            return true
        }

        // 4. Keyword searches on path + query (so rules like "/ads?" and "/ad?" match reliably)
        val rawPath = uri.path.orEmpty()
        val rawQuery = uri.query
        val pathAndQuery = (if (rawQuery != null) "$rawPath?$rawQuery" else rawPath).lowercase()
        return blockedPathKeywords.any { pathAndQuery.contains(it) }
    }

    private fun isHostBlocked(host: String): Boolean {
        if (matchesHostSuffix(host, RemoteConfigHelper.getAdBlockSet())) {
            return true
        }
        if (matchesHostSuffix(host, blockedHostSuffixes)) {
            return true
        }
        return false
    }

    private fun matchesHostSuffix(host: String, suffixSet: Set<String>): Boolean {
        if (suffixSet.isEmpty()) return false
        if (suffixSet.contains(host)) return true
        var index = host.indexOf('.')
        while (index != -1) {
            val parent = host.substring(index + 1)
            if (suffixSet.contains(parent)) {
                return true
            }
            index = host.indexOf('.', index + 1)
        }
        return false
    }

    // A WebResourceResponse wraps a one-shot stream, so never share one instance between requests.
    fun blockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        ByteArrayInputStream(ByteArray(0))
    )

    fun applyDomCleanup(webView: WebView) {
        val currentUrl = webView.url.orEmpty()
        if (currentUrl.startsWith("file:///android_asset/")) return
        webView.evaluateJavascript(DOM_CLEANUP_SCRIPT, null)
    }

    private const val DOM_CLEANUP_SCRIPT = """
(function() {
  if (location.protocol === 'file:' || (!document.head && !document.documentElement)) return;
  var css = [
    'ins.adsbygoogle,',
    '[class~="ad-container"], [class~="ad_container"], [class~="ad-wrapper"],',
    '[class~="ad_banner"], [class~="ad-banner"], [class~="adsbox"],',
    '[class~="advert"], [class~="sponsored"], [class~="promo-ad"],',
    '[id="ad-container"], [id="ad_container"], [id^="ad-slot"], [id^="ad_slot"],',
    '[id^="google_ads"], [id^="div-gpt-ad"],',
    '[data-ad], [data-ad-slot], [data-ad-client], [data-google-query-id],',
    'iframe[src*="doubleclick"], iframe[src*="googlesyndication"],',
    'iframe[src*="adnxs"], iframe[src*="taboola"], iframe[src*="outbrain"],',
    'iframe[src*="criteo"], iframe[src*="adservice"], iframe[src*="advertising"],',
    '.google-auto-placed, .adsbygoogle, .ad-placement, .ad-slot,',
    '#ad, #ads, #ad-container, #ad_wrapper, #banner-ad, #top-ad, #bottom-ad',
    '{ display: none !important; visibility: hidden !important;',
    '  height: 0 !important; max-height: 0 !important; overflow: hidden !important;',
    '  opacity: 0 !important; pointer-events: none !important; }'
  ].join(' ');

  var style = document.getElementById('tvnav-adblock-style');
  if (!style) {
    style = document.createElement('style');
    style.id = 'tvnav-adblock-style';
    style.type = 'text/css';
    style.appendChild(document.createTextNode(css));
    (document.head || document.documentElement).appendChild(style);
  }

  // Native CSS engine applies tvnav-adblock-style automatically to both existing and
  // dynamically inserted ad elements without running expensive subtree MutationObserver
  // querySelectorAll sweeps on every video/SPA frame.
})();
"""
}
