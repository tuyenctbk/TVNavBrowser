package com.tdpham.navitvbrowser.util

import android.content.Context

object AppPreferences {

    private const val PREFS = "tvnav_prefs"
    private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
    private const val KEY_HOMEPAGE = "homepage_url"
    private const val KEY_HOMEPAGE_CUSTOM = "homepage_custom"
    private const val KEY_BLOCK_EMBEDDED_ADS = "block_embedded_ads"
    private const val KEY_FORCE_DARK_MODE = "force_dark_mode"
    private const val KEY_AUTO_FULLSCREEN = "auto_fullscreen"
    private const val KEY_APP_THEME = "app_interface_theme"
    private const val KEY_CUSTOM_AD_RULES = "custom_ad_rules"
    private const val KEY_ADBLOCK_ALLOWED_HOSTS = "adblock_allowed_hosts"
    private const val KEY_FIRESTORE_SYNC_ENABLED = "firestore_sync_enabled"
    private const val KEY_SYNC_USER_ID = "sync_user_id"
    private const val KEY_HAS_CUSTOM_SYNC_USER_ID = "has_custom_sync_user_id"
    private const val KEY_MOUSE_SPEED = "mouse_speed"
    private const val KEY_SITE_DESKTOP_PREFIX = "site_desktop_"
    private const val KEY_SITE_ZOOM_PREFIX = "site_zoom_"
    private const val KEY_AUTO_CACHE_CLEANUP = "auto_cache_cleanup_30d"
    private const val KEY_RESTORE_TABS_ON_STARTUP = "restore_tabs_on_startup"
    private const val KEY_SEARCH_ENGINE = "default_search_engine"
    const val DASHBOARD_ASSET_URL = "file:///android_asset/dashboard.html"
    private const val DEFAULT_HOMEPAGE = "https://www.google.com"

    const val THEME_DARK = "dark"
    const val THEME_LIGHT = "light"

    const val MOUSE_SPEED_SLOW = "slow"
    const val MOUSE_SPEED_NORMAL = "normal"
    const val MOUSE_SPEED_FAST = "fast"

    fun getAppTheme(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_APP_THEME, THEME_DARK) ?: THEME_DARK

    fun setAppTheme(context: Context, theme: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_THEME, theme)
            .apply()
    }

    fun isLightTheme(context: Context): Boolean = getAppTheme(context) == THEME_LIGHT

    fun getCustomAdRules(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_CUSTOM_AD_RULES, emptySet()) ?: emptySet()

    fun addCustomAdRule(context: Context, rule: String): Boolean {
        val trimmed = rule.trim().lowercase()
        if (trimmed.length < 3) return false
        val current = getCustomAdRules(context).toMutableSet()
        current.add(trimmed)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_CUSTOM_AD_RULES, current)
            .apply()
        return true
    }

    fun removeCustomAdRule(context: Context, rule: String) {
        val current = getCustomAdRules(context).toMutableSet()
        if (current.remove(rule.trim().lowercase())) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(KEY_CUSTOM_AD_RULES, current)
                .apply()
        }
    }

    fun getAdBlockAllowedHosts(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_ADBLOCK_ALLOWED_HOSTS, emptySet())
            ?.toSet()
            ?: emptySet()

    fun addAdBlockAllowedHost(context: Context, rawHost: String): Boolean {
        val clean = EmbeddedAdBlocker.normalizeHost(rawHost)
        if (clean.length < 3 || !clean.contains('.')) return false
        val current = getAdBlockAllowedHosts(context).toMutableSet()
        current.add(clean)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_ADBLOCK_ALLOWED_HOSTS, current)
            .apply()
        EmbeddedAdBlocker.updateAllowedHosts(current)
        return true
    }

    fun removeAdBlockAllowedHost(context: Context, rawHost: String): Boolean {
        val clean = EmbeddedAdBlocker.normalizeHost(rawHost)
        if (clean.isEmpty()) return false
        val current = getAdBlockAllowedHosts(context).toMutableSet()
        var removed = current.remove(clean)
        var idx = clean.indexOf('.')
        while (idx != -1) {
            val parent = clean.substring(idx + 1)
            if (current.remove(parent)) {
                removed = true
            }
            idx = clean.indexOf('.', idx + 1)
        }
        if (removed) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(KEY_ADBLOCK_ALLOWED_HOSTS, current)
                .apply()
            EmbeddedAdBlocker.updateAllowedHosts(current)
        }
        return removed
    }

    fun isHostAdBlockAllowed(context: Context, rawHost: String?): Boolean {
        val clean = EmbeddedAdBlocker.normalizeHost(rawHost)
        if (clean.isEmpty()) return false
        val allowed = getAdBlockAllowedHosts(context)
        if (allowed.contains(clean)) return true
        var idx = clean.indexOf('.')
        while (idx != -1) {
            if (allowed.contains(clean.substring(idx + 1))) return true
            idx = clean.indexOf('.', idx + 1)
        }
        return false
    }

    fun isFirestoreSyncEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_FIRESTORE_SYNC_ENABLED, true)

    fun setFirestoreSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FIRESTORE_SYNC_ENABLED, enabled)
            .apply()
    }

    fun sanitizeSyncUserId(raw: String): String {
        return raw.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
    }

    fun getSyncUserId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var userId = prefs.getString(KEY_SYNC_USER_ID, null)
        if (userId.isNullOrBlank()) {
            userId = "tv_user_" + java.util.UUID.randomUUID().toString().take(8)
            prefs.edit().putString(KEY_SYNC_USER_ID, userId).apply()
        } else {
            val clean = sanitizeSyncUserId(userId)
            if (clean != userId && clean.isNotEmpty()) {
                prefs.edit().putString(KEY_SYNC_USER_ID, clean).apply()
                return clean
            }
        }
        return userId
    }

    fun hasCustomSyncUserId(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HAS_CUSTOM_SYNC_USER_ID, false)

    fun markSyncOptedIn(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_CUSTOM_SYNC_USER_ID, false)) {
            prefs.edit().putBoolean(KEY_HAS_CUSTOM_SYNC_USER_ID, true).apply()
        }
    }

    /**
     * Automatic background Firestore sync only runs when sync is enabled AND the user has
     * explicitly configured/used cloud sync, preventing unauthenticated gRPC/SQLite startup churn
     * for single-device offline TV users.
     */
    fun isAutoCloudSyncActive(context: Context): Boolean =
        isFirestoreSyncEnabled(context) && hasCustomSyncUserId(context)

    fun setSyncUserId(context: Context, userId: String) {
        val clean = sanitizeSyncUserId(userId)
        if (clean.isEmpty()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SYNC_USER_ID, clean)
            .putBoolean(KEY_HAS_CUSTOM_SYNC_USER_ID, true)
            .apply()
    }

    fun isOnboardingComplete(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ONBOARDING_COMPLETE, false)

    fun setOnboardingComplete(context: Context, complete: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ONBOARDING_COMPLETE, complete)
            .apply()
    }

    fun getHomepage(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_HOMEPAGE, DASHBOARD_ASSET_URL) ?: DASHBOARD_ASSET_URL

    fun setHomepage(context: Context, url: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HOMEPAGE, url)
            .putBoolean(KEY_HOMEPAGE_CUSTOM, true)
            .apply()
    }

    fun clearCustomHomepage(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_HOMEPAGE)
            .putBoolean(KEY_HOMEPAGE_CUSTOM, false)
            .apply()
    }

    fun hasCustomHomepage(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HOMEPAGE_CUSTOM, false)

    fun resolveHomepage(context: Context): String {
        if (hasCustomHomepage(context)) {
            val custom = getHomepage(context)
            if (custom.isNotBlank()) return custom
        }
        val remoteUrl = RemoteConfigHelper.getHomepageUrl()
        return if (remoteUrl.isNotBlank() && remoteUrl != DEFAULT_HOMEPAGE) {
            remoteUrl
        } else {
            DASHBOARD_ASSET_URL
        }
    }

    @Volatile
    private var cachedBlockEmbeddedAds: Boolean? = null

    @Volatile
    private var cachedAutoFullscreen: Boolean? = null

    @Volatile
    private var cachedForceDarkMode: Boolean? = null

    fun isBlockEmbeddedAdsEnabled(context: Context): Boolean {
        val cached = cachedBlockEmbeddedAds
        if (cached != null) return cached
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BLOCK_EMBEDDED_ADS, true)
        cachedBlockEmbeddedAds = value
        return value
    }

    fun setBlockEmbeddedAdsEnabled(context: Context, enabled: Boolean) {
        cachedBlockEmbeddedAds = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BLOCK_EMBEDDED_ADS, enabled)
            .apply()
    }

    fun isForceDarkModeEnabled(context: Context): Boolean {
        val cached = cachedForceDarkMode
        if (cached != null) return cached
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_FORCE_DARK_MODE, false)
        cachedForceDarkMode = value
        return value
    }

    fun setForceDarkModeEnabled(context: Context, enabled: Boolean) {
        if (cachedForceDarkMode == enabled) return
        cachedForceDarkMode = enabled
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_FORCE_DARK_MODE, false) == enabled) return
        prefs.edit()
            .putBoolean(KEY_FORCE_DARK_MODE, enabled)
            .apply()
    }

    fun isAutoFullscreenEnabled(context: Context): Boolean {
        val cached = cachedAutoFullscreen
        if (cached != null) return cached
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_FULLSCREEN, false)
        cachedAutoFullscreen = value
        return value
    }

    fun setAutoFullscreenEnabled(context: Context, enabled: Boolean) {
        cachedAutoFullscreen = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_FULLSCREEN, enabled)
            .apply()
    }

    fun getMouseSpeed(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MOUSE_SPEED, MOUSE_SPEED_NORMAL) ?: MOUSE_SPEED_NORMAL

    fun setMouseSpeed(context: Context, speed: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MOUSE_SPEED, speed)
            .apply()
    }

    fun getMouseSpeedMultiplier(context: Context): Float =
        when (getMouseSpeed(context)) {
            MOUSE_SPEED_SLOW -> 0.65f
            MOUSE_SPEED_FAST -> 1.35f
            else -> 0.92f
        }

    fun hasSiteDesktopModeOverride(context: Context, host: String): Boolean {
        val cleanHost = EmbeddedAdBlocker.normalizeHost(host)
        if (cleanHost.isEmpty()) return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .contains(KEY_SITE_DESKTOP_PREFIX + cleanHost)
    }

    fun getSiteDesktopMode(context: Context, host: String): Boolean {
        val cleanHost = EmbeddedAdBlocker.normalizeHost(host)
        if (cleanHost.isEmpty()) return true
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SITE_DESKTOP_PREFIX + cleanHost, true)
    }

    fun setSiteDesktopMode(context: Context, host: String, isDesktop: Boolean) {
        val cleanHost = EmbeddedAdBlocker.normalizeHost(host)
        if (cleanHost.isEmpty()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SITE_DESKTOP_PREFIX + cleanHost, isDesktop)
            .apply()
    }

    fun hasSiteTextZoomOverride(context: Context, host: String): Boolean {
        val cleanHost = EmbeddedAdBlocker.normalizeHost(host)
        if (cleanHost.isEmpty()) return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .contains(KEY_SITE_ZOOM_PREFIX + cleanHost)
    }

    fun getSiteTextZoom(context: Context, host: String): Int {
        val cleanHost = EmbeddedAdBlocker.normalizeHost(host)
        if (cleanHost.isEmpty()) return 100
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_SITE_ZOOM_PREFIX + cleanHost, 100)
            .coerceIn(75, 200)
    }

    fun setSiteTextZoom(context: Context, host: String, zoomPercent: Int) {
        val cleanHost = EmbeddedAdBlocker.normalizeHost(host)
        if (cleanHost.isEmpty()) return
        val clamped = zoomPercent.coerceIn(75, 200)
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (clamped == 100) {
            editor.remove(KEY_SITE_ZOOM_PREFIX + cleanHost)
        } else {
            editor.putInt(KEY_SITE_ZOOM_PREFIX + cleanHost, clamped)
        }
        editor.apply()
    }

    fun hasAnySiteViewOverride(context: Context, host: String): Boolean {
        return hasSiteDesktopModeOverride(context, host) || hasSiteTextZoomOverride(context, host)
    }

    fun isAutoCacheCleanupEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_CACHE_CLEANUP, true)

    fun setAutoCacheCleanupEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CACHE_CLEANUP, enabled)
            .apply()
    }

    fun isRestoreTabsOnStartupEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_RESTORE_TABS_ON_STARTUP, true)

    fun setRestoreTabsOnStartupEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RESTORE_TABS_ON_STARTUP, enabled)
            .apply()
    }

    fun getSearchEngine(context: Context): SearchEngine {
        val storedId = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SEARCH_ENGINE, SearchEngine.DEFAULT.id)
        return SearchEngine.fromId(storedId)
    }

    fun setSearchEngine(context: Context, engine: SearchEngine) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SEARCH_ENGINE, engine.id)
            .apply()
    }

    /**
     * Removes per-site UI preferences (desktop mode & text zoom) for hosts that have been
     * purged due to prolonged inactivity so SharedPreferences do not grow unbounded.
     */
    fun clearSitePreferencesForHost(context: Context, host: String) {
        val cleanHost = EmbeddedAdBlocker.normalizeHost(host)
        if (cleanHost.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val desktopKey = KEY_SITE_DESKTOP_PREFIX + cleanHost
        val zoomKey = KEY_SITE_ZOOM_PREFIX + cleanHost
        if (prefs.contains(desktopKey) || prefs.contains(zoomKey)) {
            prefs.edit()
                .remove(desktopKey)
                .remove(zoomKey)
                .apply()
        }
    }
}
