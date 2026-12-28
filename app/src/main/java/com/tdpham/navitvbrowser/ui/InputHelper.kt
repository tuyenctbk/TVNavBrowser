package com.tdpham.navitvbrowser.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent

object InputHelper {

    fun isMouseEvent(event: MotionEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_MOUSE) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE))

    fun isTouchEvent(event: MotionEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
            event.isFromSource(InputDevice.SOURCE_TOUCHPAD)

    /**
     * Returns true when running on an Android TV / Leanback device or any device without a
     * physical touchscreen. Used to default Virtual Mouse ON for TV remotes and OFF for phones/tablets.
     */
    fun isTelevision(context: Context): Boolean {
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true
        }
        val pm = context.packageManager
        val hasLeanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val hasTouchscreen = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        return hasLeanback || !hasTouchscreen
    }
}
