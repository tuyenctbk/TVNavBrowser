package com.tdpham.navitvbrowser.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import com.tdpham.navitvbrowser.R
import com.tdpham.navitvbrowser.util.FirebaseInitializer
import com.tdpham.navitvbrowser.util.RatingHelper
import com.tdpham.navitvbrowser.util.ShareHelper

/**
 * Opt-in community support dialog opened only when the user explicitly taps
 * "Support Development" inside Settings. Contains no simulated billing or
 * external payment steering so it stays strictly compliant with Google Play
 * Payments Policy.
 */
object DonationDialogHelper {

    fun showDonationDialog(activity: Activity, onSupporterStateChanged: (() -> Unit)? = null) {
        if (activity.isFinishing || activity.isDestroyed) return

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)

        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_donation, null)
        view.setBackgroundResource(ThemeHelper.getOverlayCardBackground(activity))
        dialog.setContentView(view)

        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val textPrimary = ThemeHelper.getTextPrimaryColor(activity)
        val textSecondary = ThemeHelper.getTextSecondaryColor(activity)
        val btnBg = ThemeHelper.getToolbarButtonBackground(activity)

        view.findViewById<TextView>(R.id.tvDonationTitle)
            ?.setTextColor(ThemeHelper.getAccentColor(activity))
        view.findViewById<TextView>(R.id.tvDonationSubtitle)
            ?.setTextColor(textSecondary)

        val btnClose = view.findViewById<ImageButton>(R.id.btnCloseDonation).apply {
            setBackgroundResource(btnBg)
            imageTintList = ColorStateList.valueOf(textPrimary)
        }
        val btnRate = view.findViewById<Button>(R.id.btnSupportRate).apply {
            setBackgroundResource(btnBg)
            setTextColor(textPrimary)
        }
        val btnShare = view.findViewById<Button>(R.id.btnSupportShare).apply {
            setBackgroundResource(btnBg)
            setTextColor(textPrimary)
        }

        FocusAnimationHelper.applyAll(btnClose, btnRate, btnShare)

        btnRate.setOnClickListener {
            FirebaseInitializer.logEvent("support_action", mapOf("action" to "rate"))
            dialog.dismissSafely()
            RatingHelper.launchInAppReview(activity)
            onSupporterStateChanged?.invoke()
        }

        btnShare.setOnClickListener {
            FirebaseInitializer.logEvent("support_action", mapOf("action" to "share"))
            dialog.dismissSafely()
            ShareHelper.showShareDialog(activity)
        }

        btnClose.setOnClickListener { dialog.dismissSafely() }

        dialog.show()
        FocusAnimationHelper.animateModalCardIn(view)
        btnRate.requestFocus()
    }
}
