package com.tdpham.navitvbrowser.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.core.net.toUri
import com.tdpham.navitvbrowser.R
import com.tdpham.navitvbrowser.ui.ThemeHelper
import com.tdpham.navitvbrowser.ui.dismissSafely

object UpdateHelper {

    private const val PREFS = "update_prefs"
    private const val KEY_LAST_CHECKED_VERSION = "last_suggested_version"

    fun maybeShowUpdateDialog(activity: Activity): Boolean {
        val latestVersion = RemoteConfigHelper.getLatestVersionCode()
        val currentVersion = com.tdpham.navitvbrowser.BuildConfig.VERSION_CODE

        if (latestVersion > 0 && latestVersion > currentVersion) {
            EngagementHelper.recordUpdateCheck(activity)
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSuggested = prefs.getInt(KEY_LAST_CHECKED_VERSION, 0)

            if (latestVersion > lastSuggested) {
                showDialog(activity, latestVersion)
                return true
            }
        }
        return false
    }

    private fun showDialog(activity: Activity, latestVersion: Int) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity, ThemeHelper.getDialogTheme(activity))
            .setTitle(R.string.update_available_title)
            .setMessage(R.string.update_available_message)
            .setPositiveButton(R.string.update_now) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely() ?: dialog.dismiss()
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                    putInt(KEY_LAST_CHECKED_VERSION, latestVersion)
                }
                val updateUrl = RemoteConfigHelper.getUpdateUrl()
                val url = updateUrl.ifBlank { "market://details?id=${activity.packageName}" }
                
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                } catch (_: Exception) {
                    try {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=${activity.packageName}".toUri()))
                    } catch (e: Exception) {
                        Toast.makeText(
                            activity,
                            activity.getString(
                                R.string.error_generic_app,
                                e.message?.takeIf { it.isNotBlank() }
                                    ?: activity.getString(R.string.error_update_open_failed)
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton(R.string.update_later) { dialog, _ ->
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                    putInt(KEY_LAST_CHECKED_VERSION, latestVersion)
                }
                (dialog as? AlertDialog)?.dismissSafely() ?: dialog.dismiss()
            }
            .setOnCancelListener {
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                    putInt(KEY_LAST_CHECKED_VERSION, latestVersion)
                }
            }
            .setCancelable(true)
            .show()
    }
}
