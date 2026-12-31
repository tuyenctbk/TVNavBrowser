package com.tdpham.navitvbrowser.update

import android.app.AlertDialog
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import com.tdpham.navitvbrowser.R

class InAppUpdateDialogObserver(
    private val activity: ComponentActivity,
    private val controller: InAppUpdateController
) {
    private var activeDialog: AlertDialog? = null
    private var shownForStatus: InAppUpdateStatus? = null

    fun observe() {
        activity.lifecycleScope.launch {
            controller.uiState.collectLatest { state ->
                if (activity.isFinishing || activity.isDestroyed) return@collectLatest
                when (state.status) {
                    InAppUpdateStatus.DOWNLOADED -> {
                        if (shownForStatus != InAppUpdateStatus.DOWNLOADED) {
                            dismissDialog()
                            shownForStatus = InAppUpdateStatus.DOWNLOADED
                            activeDialog = AlertDialog.Builder(activity)
                                .setTitle(R.string.in_app_update_ready_title)
                                .setMessage(R.string.in_app_update_ready_desc)
                                .setPositiveButton(R.string.in_app_update_btn_restart) { _, _ ->
                                    controller.completeUpdate()
                                }
                                .setNegativeButton(R.string.in_app_update_btn_dismiss) { _, _ ->
                                    controller.dismissBanner()
                                }
                                .setOnDismissListener { activeDialog = null }
                                .show()
                        }
                    }
                    InAppUpdateStatus.UPDATE_AVAILABLE -> {
                        if (!state.isImmediateRequired && shownForStatus != InAppUpdateStatus.UPDATE_AVAILABLE) {
                            dismissDialog()
                            shownForStatus = InAppUpdateStatus.UPDATE_AVAILABLE
                            activeDialog = AlertDialog.Builder(activity)
                                .setTitle(R.string.in_app_update_available_title)
                                .setMessage(R.string.in_app_update_available_desc)
                                .setPositiveButton(R.string.in_app_update_btn_update) { _, _ ->
                                    controller.startAvailableUpdate()
                                }
                                .setNegativeButton(R.string.in_app_update_btn_dismiss) { _, _ ->
                                    controller.dismissBanner()
                                }
                                .setOnDismissListener { activeDialog = null }
                                .show()
                        }
                    }
                    else -> {
                        if (state.status == InAppUpdateStatus.IDLE || state.status == InAppUpdateStatus.UP_TO_DATE) {
                            shownForStatus = null
                            dismissDialog()
                        }
                    }
                }
            }
        }
    }

    fun dismissDialog() {
        activeDialog?.dismiss()
        activeDialog = null
    }
}
