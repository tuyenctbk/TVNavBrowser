package com.tdpham.navitvbrowser.ui

import android.app.Activity
import android.app.Dialog
import android.os.Build
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.tdpham.navitvbrowser.R

/**
 * Mitigates the Android 14 (API 34) AOSP framework NPE in
 * `ViewRootImpl.getAccessibilityFocusedRect()` where a queued
 * `MSG_CLEAR_ACCESSIBILITY_FOCUS_HOST` message dereferences `mView.mContext`
 * after `ViewRootImpl.doDie()` sets `mView = null`.
 *
 * Clearing accessibility focus synchronously while the window's root view is
 * still attached narrows that teardown race window.
 */
object AccessibilityFocusGuard {

    fun clearAccessibilityFocus(view: View?) {
        if (view == null || !view.isAttachedToWindow) return
        try {
            if (view.isAccessibilityFocused) {
                view.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS,
                    null
                )
            }
            view.clearFocus()
        } catch (_: Throwable) {
            // Best-effort guard against framework accessibility race conditions.
        }
    }

    fun clearWindowAccessibilityFocus(activity: Activity) {
        try {
            clearAccessibilityFocus(activity.currentFocus)
            val decor = activity.window?.decorView
            if (decor != null && decor.isAttachedToWindow) {
                decor.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS,
                    null
                )
            }
        } catch (_: Throwable) {
            // Best-effort guard.
        }
    }

    fun clearDialogAccessibilityFocus(dialog: Dialog) {
        try {
            clearAccessibilityFocus(dialog.currentFocus)
            val decor = dialog.window?.decorView
            if (decor != null && decor.isAttachedToWindow) {
                decor.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS,
                    null
                )
            }
        } catch (_: Throwable) {
            // Best-effort guard.
        }
    }
}

fun Activity.applySmoothOpenTransition() {
    if (Build.VERSION.SDK_INT >= 34) {
        overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_OPEN,
            R.anim.fade_in,
            R.anim.fade_out
        )
    } else {
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
    }
}

fun Activity.applySmoothCloseTransition() {
    if (Build.VERSION.SDK_INT >= 34) {
        overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_CLOSE,
            R.anim.fade_in,
            R.anim.fade_out
        )
    } else {
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
    }
}

fun Activity.finishSafely() {
    if (isFinishing || isDestroyed) return
    AccessibilityFocusGuard.clearWindowAccessibilityFocus(this)
    finish()
    applySmoothCloseTransition()
}

fun Activity.recreateSafely() {
    if (isFinishing || isDestroyed) return
    AccessibilityFocusGuard.clearWindowAccessibilityFocus(this)
    recreate()
}

fun Dialog.dismissSafely() {
    try {
        if (isShowing) {
            AccessibilityFocusGuard.clearDialogAccessibilityFocus(this)
            dismiss()
        }
    } catch (_: Throwable) {
        // Ignore teardown exceptions if host activity window is already detached.
    }
}
