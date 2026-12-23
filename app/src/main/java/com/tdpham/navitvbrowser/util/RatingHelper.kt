package com.tdpham.navitvbrowser.util

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.android.play.core.review.ReviewManagerFactory
import com.tdpham.navitvbrowser.R
import com.tdpham.navitvbrowser.ui.ThemeHelper
import com.tdpham.navitvbrowser.ui.dismissSafely

object RatingHelper {

    private const val PREFS = "tvnav_prefs"
    private const val KEY_DONT_SHOW_AGAIN = "dont_show_again"
    private const val KEY_LAST_REMIND_TIME = "last_rating_remind_time"

    fun isRatingDismissed(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DONT_SHOW_AGAIN, false)
    }

    fun canShowRatingDialog(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONT_SHOW_AGAIN, false)) return false
        val lastRemind = prefs.getLong(KEY_LAST_REMIND_TIME, 0L)
        val now = System.currentTimeMillis()
        return (now - lastRemind >= 30L * 24 * 60 * 60 * 1000L)
    }

    fun showRatingDialog(activity: Activity, onDismissedPermanently: (() -> Unit)? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONT_SHOW_AGAIN, false)) {
            onDismissedPermanently?.invoke()
            return
        }

        FirebaseInitializer.logEvent("rating_prompt_shown")
        AlertDialog.Builder(activity, ThemeHelper.getDialogTheme(activity))
            .setTitle(R.string.rating_title)
            .setMessage(R.string.rating_message)
            .setPositiveButton(R.string.rating_rate) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely() ?: dialog.dismiss()
                prefs.edit().putBoolean(KEY_DONT_SHOW_AGAIN, true).apply()
                onDismissedPermanently?.invoke()
                FirebaseInitializer.logEvent("rating_prompt_action", mapOf("action" to "rate"))
                launchInAppReview(activity)
            }
            .setNegativeButton(R.string.rating_remind_later) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely() ?: dialog.dismiss()
                prefs.edit().putLong(KEY_LAST_REMIND_TIME, System.currentTimeMillis()).apply()
                FirebaseInitializer.logEvent("rating_prompt_action", mapOf("action" to "remind_later"))
            }
            .setNeutralButton(R.string.rating_no_thanks) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely() ?: dialog.dismiss()
                prefs.edit().putBoolean(KEY_DONT_SHOW_AGAIN, true).apply()
                onDismissedPermanently?.invoke()
                FirebaseInitializer.logEvent("rating_prompt_action", mapOf("action" to "no_thanks"))
            }
            .setCancelable(true)
            .create()
            .show()
    }

    fun launchInAppReview(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        try {
            val manager = ReviewManagerFactory.create(activity)
            manager.requestReviewFlow().addOnCompleteListener { task ->
                if (activity.isFinishing || activity.isDestroyed) return@addOnCompleteListener
                if (task.isSuccessful) {
                    manager.launchReviewFlow(activity, task.result)
                } else {
                    openPlayStore(activity)
                }
            }
        } catch (_: Exception) {
            if (!activity.isFinishing && !activity.isDestroyed) {
                openPlayStore(activity)
            }
        }
    }

    private fun openPlayStore(activity: Activity) {
        val packageName = activity.packageName
        val marketIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("market://details?id=$packageName")
        )
        try {
            activity.startActivity(marketIntent)
        } catch (_: Exception) {
            try {
                activity.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
                    )
                )
            } catch (_: Exception) {
                // No Play Store or external browser handler installed on this device.
            }
        }
    }
}
