package com.tdpham.navitvbrowser.ui

import android.app.Activity
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.tdpham.navitvbrowser.R
import com.tdpham.navitvbrowser.companion.PhoneCompanionServer
import com.tdpham.navitvbrowser.util.QrCodeGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Displays the Phone-to-TV Companion QR dialog so users can scan from their phone
 * over local Wi-Fi to send URLs, search queries, page text, and remote actions.
 */
class PhoneCompanionDialogHelper(
    private val activity: Activity
) {

    private var activeDialog: AlertDialog? = null
    private var statusView: TextView? = null

    val isShowing: Boolean
        get() = activeDialog?.isShowing == true

    fun show(
        session: PhoneCompanionServer.SessionInfo?,
        alreadyConnected: Boolean,
        onKeepActiveAndHide: () -> Unit,
        onStopSession: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        dismiss()

        if (session == null) {
            val errorDialog = AlertDialog.Builder(activity, ThemeHelper.getDialogTheme(activity))
                .setTitle(R.string.companion_title)
                .setMessage(R.string.companion_no_wifi_error)
                .setPositiveButton(android.R.string.ok, null)
                .create()
            errorDialog.setOnDismissListener {
                if (activeDialog === errorDialog) {
                    activeDialog = null
                    statusView = null
                }
            }
            activeDialog = errorDialog
            errorDialog.show()
            return
        }

        val dialogView = activity.layoutInflater.inflate(R.layout.dialog_phone_companion, null)
        val tvStatus = dialogView.findViewById<TextView>(R.id.tvCompanionStatus)
        val ivQr = dialogView.findViewById<ImageView>(R.id.ivCompanionQr)
        val tvAddress = dialogView.findViewById<TextView>(R.id.tvCompanionAddress)
        val tvHint = dialogView.findViewById<TextView>(R.id.tvCompanionHint)

        tvStatus.setBackgroundResource(ThemeHelper.getStepBadgeBackground(activity))
        tvStatus.setTextColor(ThemeHelper.getAccentColor(activity))
        tvStatus.text = activity.getString(
            if (alreadyConnected) R.string.companion_status_connected else R.string.companion_status_waiting
        )
        tvAddress.text = session.displayUrl
        tvAddress.setTextColor(ThemeHelper.getTextPrimaryColor(activity))
        tvHint.setTextColor(ThemeHelper.getTextSecondaryColor(activity))
        statusView = tvStatus

        val dialog = AlertDialog.Builder(activity, ThemeHelper.getDialogTheme(activity))
            .setTitle(R.string.companion_title)
            .setView(dialogView)
            .setPositiveButton(R.string.companion_keep_active) { _, _ ->
                onKeepActiveAndHide()
            }
            .setNegativeButton(R.string.companion_stop) { _, _ ->
                onStopSession()
            }
            .create()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var qrJob: Job? = null

        dialog.setOnDismissListener {
            qrJob?.cancel()
            scope.cancel()
            if (activeDialog === dialog) {
                activeDialog = null
                statusView = null
            }
        }

        activeDialog = dialog
        dialog.show()

        qrJob = scope.launch {
            val bitmap = withContext(Dispatchers.Default) {
                QrCodeGenerator.generateQrCode(session.qrUrl, 480, 480)
            }
            if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                if (bitmap != null) {
                    ivQr.visibility = View.VISIBLE
                    ivQr.setImageBitmap(bitmap)
                } else {
                    ivQr.visibility = View.GONE
                }
            }
        }
    }

    fun markPhoneConnected() {
        statusView?.text = activity.getString(R.string.companion_status_connected)
    }

    fun dismiss() {
        activeDialog?.dismissSafely()
        activeDialog = null
        statusView = null
    }
}
