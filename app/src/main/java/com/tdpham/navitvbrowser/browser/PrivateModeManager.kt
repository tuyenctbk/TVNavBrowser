package com.tdpham.navitvbrowser.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase

/**
 * Pure-Kotlin state machine and privacy rules for Private Browsing Mode on shared TVs.
 * Keeps every privacy decision (history skip, session-save skip, dashboard redaction,
 * and auto-wipe triggers) deterministic and testable on the local JVM.
 */
class PrivateSessionPolicy {

    var isPrivateMode: Boolean = false
        private set

    var hadPrivateActivity: Boolean = false
        private set

    fun enterPrivateMode(): Boolean {
        if (isPrivateMode) return false
        isPrivateMode = true
        hadPrivateActivity = true
        return true
    }

    /**
     * Exits private mode and returns true when browsing data must be wiped.
     */
    fun exitPrivateMode(): Boolean {
        if (!isPrivateMode) return false
        isPrivateMode = false
        val shouldWipe = hadPrivateActivity
        hadPrivateActivity = false
        return shouldWipe
    }

    /**
     * Called when the Activity is terminating. Returns true if an active private session
     * must be auto-wiped before shutdown.
     */
    fun shouldAutoWipeOnTerminate(): Boolean {
        return isPrivateMode || hadPrivateActivity
    }

    fun shouldRecordHistory(): Boolean = !isPrivateMode

    fun shouldRecordSiteActivity(): Boolean = !isPrivateMode

    fun shouldPersistTabSession(): Boolean = !isPrivateMode

    fun shouldShowHistorySuggestions(): Boolean = !isPrivateMode

    fun shouldRedactDashboardRecents(): Boolean = isPrivateMode

    fun shouldSaveFormData(): Boolean = !isPrivateMode
}

/**
 * Executes a thorough WebView privacy wipe when leaving Private Mode or closing the app
 * while Private Mode is active.
 */
object PrivateBrowsingCleaner {

    fun wipePrivateSessionData(
        context: Context,
        activeWebViews: List<WebView> = emptyList(),
        onComplete: (() -> Unit)? = null
    ) {
        var clearedCache = false
        activeWebViews.forEach { wv ->
            runCatching {
                wv.stopLoading()
                wv.clearHistory()
                wv.clearFormData()
                if (!clearedCache) {
                    wv.clearCache(true)
                    clearedCache = true
                }
            }
        }

        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies {
                runCatching { cookieManager.flush() }
                onComplete?.invoke()
            }
        }.onFailure {
            onComplete?.invoke()
        }

        runCatching {
            WebStorage.getInstance().deleteAllData()
        }

        runCatching {
            @Suppress("DEPRECATION")
            WebViewDatabase.getInstance(context.applicationContext)?.apply {
                clearFormData()
                clearHttpAuthUsernamePassword()
            }
        }
    }
}
