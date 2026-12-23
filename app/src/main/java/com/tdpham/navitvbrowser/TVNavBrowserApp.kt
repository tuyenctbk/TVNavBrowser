package com.tdpham.navitvbrowser

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.ktx.analytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.ktx.Firebase
import com.tdpham.navitvbrowser.util.RemoteConfigHelper
import com.tdpham.navitvbrowser.util.WebViewCacheManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TVNavBrowserApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        try {
            FirebaseApp.initializeApp(this)
            FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(true)
        } catch (_: Exception) {
            // Safe fallback on AOSP / de-Googled Android TV boxes without GMS
        }

        // Defer non-critical background initialization past the cold-start first-frame window
        // so WorkManager SQLite, RemoteConfig, and Analytics do not contend with Chromium/Mali startup.
        appScope.launch {
            delay(4_000L)
            try {
                Firebase.analytics.logEvent("app_open", null)
            } catch (_: Exception) {}
            try {
                RemoteConfigHelper.fetchAndActivate()
            } catch (_: Exception) {}
            try {
                WebViewCacheManager.initialize(this@TVNavBrowserApp)
            } catch (_: Exception) {}
        }
    }
}
