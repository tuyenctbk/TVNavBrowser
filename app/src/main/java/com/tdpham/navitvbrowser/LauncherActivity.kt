package com.tdpham.navitvbrowser

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.webkit.WebViewCompat
import com.tdpham.navitvbrowser.util.AppPreferences

class LauncherActivity : ComponentActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var launchRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Check if WebView is available before proceeding
        if (!isWebViewAvailable()) {
            Toast.makeText(this, getString(R.string.error_webview_missing), Toast.LENGTH_LONG).show()
            finish()
            return
        }

        // Zero-friction Time-to-Value: land smoothly in the TV Browser & Portal Dashboard
        if (!AppPreferences.isOnboardingComplete(this)) {
            AppPreferences.setOnboardingComplete(this, true)
        }

        setContentView(R.layout.activity_splash)
        val logo = findViewById<View>(R.id.ivSplashLogo)
        val title = findViewById<View>(R.id.tvSplashTitle)
        val tagline = findViewById<View>(R.id.tvSplashTagline)

        logo.alpha = 0f
        logo.scaleX = 0.88f
        logo.scaleY = 0.88f
        title.alpha = 0f
        title.translationY = 12f
        tagline.alpha = 0f
        tagline.translationY = 10f

        val interpolator = DecelerateInterpolator()
        logo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240L)
            .setInterpolator(interpolator)
            .start()
        title.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(60L)
            .setDuration(220L)
            .setInterpolator(interpolator)
            .start()
        tagline.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(110L)
            .setDuration(200L)
            .setInterpolator(interpolator)
            .start()

        val runnable = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            startActivity(Intent(this, MainActivity::class.java))
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.fade_in, android.R.anim.fade_out)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(R.anim.fade_in, android.R.anim.fade_out)
            }
            finish()
        }
        launchRunnable = runnable
        handler.postDelayed(runnable, 340L)
    }

    override fun onDestroy() {
        launchRunnable?.let { handler.removeCallbacks(it) }
        launchRunnable = null
        findViewById<View>(R.id.ivSplashLogo)?.animate()?.cancel()
        findViewById<View>(R.id.tvSplashTitle)?.animate()?.cancel()
        findViewById<View>(R.id.tvSplashTagline)?.animate()?.cancel()
        super.onDestroy()
    }

    private fun isWebViewAvailable(): Boolean {
        try {
            if (WebViewCompat.getCurrentWebViewPackage(this) != null) {
                return true
            }
        } catch (_: Exception) {
            // Fall through to fallback
        }

        return try {
            android.webkit.CookieManager.getInstance()
            true
        } catch (_: Exception) {
            false
        }
    }
}
