package com.tdpham.navitvbrowser.util

import android.app.Activity
import android.content.Context
import androidx.core.content.edit

object SmartPromptHelper {

    private const val PREFS = "prompt_prefs"
    private const val KEY_RATING_SHOWN = "rating_shown"

    private const val PEP_THRESHOLD_RATING = 35
    private const val MIN_DAYS_FOR_RATING = 7
    private const val MIN_LAUNCHES_FOR_RATING = 10
    private const val MIN_LAUNCHES_FOR_UPDATE = 3

    @Volatile
    private var hasPromptedThisSession = false

    /**
     * Checks for an update notice after launch (non-blocking, deferred past cold start).
     * Rating prompts are intentionally reserved for positive value moments via [maybeShowRatingAtValueMoment]
     * so users aren't interrupted right as they open the browser.
     */
    fun maybeShowNextPrompt(activity: Activity) {
        if (hasPromptedThisSession || activity.isFinishing || activity.isDestroyed) return

        val launches = EngagementHelper.getLaunches(activity)

        // Optional Update notice (only after user has used the app across multiple sessions)
        if (launches >= MIN_LAUNCHES_FOR_UPDATE &&
            EngagementHelper.canCheckUpdate(activity) &&
            UpdateHelper.maybeShowUpdateDialog(activity)
        ) {
            hasPromptedThisSession = true
            return
        }
    }

    /**
     * Shows the Play Store rating prompt at a high-satisfaction moment (e.g. after saving a bookmark
     * or finishing an AI page summary) once sustained multi-week engagement thresholds are met.
     */
    fun maybeShowRatingAtValueMoment(activity: Activity) {
        if (hasPromptedThisSession || activity.isFinishing || activity.isDestroyed) return

        val launches = EngagementHelper.getLaunches(activity)
        val pep = EngagementHelper.getPep(activity)
        val days = EngagementHelper.getDaysUsedCount(activity)
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        val ratingPermanentlyProcessed =
            prefs.getBoolean(KEY_RATING_SHOWN, false) || RatingHelper.isRatingDismissed(activity)

        if (!ratingPermanentlyProcessed &&
            pep >= PEP_THRESHOLD_RATING &&
            days >= MIN_DAYS_FOR_RATING &&
            launches >= MIN_LAUNCHES_FOR_RATING &&
            RatingHelper.canShowRatingDialog(activity)
        ) {
            hasPromptedThisSession = true
            RatingHelper.showRatingDialog(activity) {
                prefs.edit { putBoolean(KEY_RATING_SHOWN, true) }
            }
        }
    }
}
