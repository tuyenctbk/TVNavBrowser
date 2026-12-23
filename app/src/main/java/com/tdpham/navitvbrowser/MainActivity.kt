package com.tdpham.navitvbrowser

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.text.TextUtils
import android.webkit.RenderProcessGoneDetail
import androidx.annotation.RequiresApi
import org.json.JSONTokener
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Message
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.content.res.ColorStateList
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewRenderProcess
import androidx.webkit.WebViewRenderProcessClient
import android.view.LayoutInflater
import android.widget.LinearLayout
import org.json.JSONObject
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.tdpham.navitvbrowser.ui.ThemeHelper
import com.tdpham.navitvbrowser.ui.applySmoothOpenTransition
import com.tdpham.navitvbrowser.ui.finishSafely
import com.tdpham.navitvbrowser.ui.recreateSafely
import com.tdpham.navitvbrowser.data.entity.BookmarkEntity
import kotlinx.coroutines.flow.collectLatest
import com.tdpham.navitvbrowser.data.db.BrowserDatabase
import com.tdpham.navitvbrowser.data.repository.BookmarkRepository
import com.tdpham.navitvbrowser.data.repository.HistoryRepository
import com.tdpham.navitvbrowser.data.repository.ReadLaterRepository
import com.tdpham.navitvbrowser.data.sync.BookmarkSyncManager
import com.tdpham.navitvbrowser.ui.FocusAnimationHelper
import com.tdpham.navitvbrowser.ui.InputHelper
import com.tdpham.navitvbrowser.ui.VirtualCursorController
import com.tdpham.navitvbrowser.util.WebViewMemoryManager
import com.tdpham.navitvbrowser.util.AiHelper
import com.tdpham.navitvbrowser.util.AppPreferences
import com.tdpham.navitvbrowser.util.EmbeddedAdBlocker
import com.tdpham.navitvbrowser.util.EngagementHelper
import com.tdpham.navitvbrowser.util.FirebaseInitializer
import com.tdpham.navitvbrowser.util.RatingHelper
import com.tdpham.navitvbrowser.util.RemoteConfigHelper
import com.tdpham.navitvbrowser.util.SmartPromptHelper
import com.tdpham.navitvbrowser.util.UpdateHelper
import com.tdpham.navitvbrowser.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_URL = "extra_url"
        private const val KEY_SAVED_URL = "saved_url"
        private const val KEY_MOUSE_MODE = "mouse_mode"
        private const val VOICE_SEARCH_REQUEST_CODE = 999
        private const val RECORD_AUDIO_PERMISSION_CODE = 1001
        private const val MAX_OFFLINE_TEXT_CHARS = 100_000
        private const val MAX_POPUP_WEBVIEWS = 2
        private const val TRUSTED_ASSET_PREFIX = "file:///android_asset/"

        /**
         * Set when the WebView renderer dies so the recreated Activity starts on the homepage
         * instead of reloading the page that just crashed (which would cause a crash loop).
         */
        @Volatile
        private var recoverToHomepage = false
    }

    private lateinit var webView: WebView
    private lateinit var urlInput: EditText
    private lateinit var btnBack: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var btnRefresh: ImageButton
    private lateinit var btnHome: ImageButton
    private lateinit var btnBookmark: ImageButton
    private lateinit var btnReadLater: ImageButton
    private lateinit var btnShowBookmarks: ImageButton
    private lateinit var btnShowHistory: ImageButton
    private lateinit var btnDesktopMode: ImageButton
    private lateinit var btnVoiceSearch: ImageButton
    private lateinit var btnSummarize: ImageButton
    private lateinit var btnSettings: ImageButton
    private lateinit var btnGameMode: ImageButton
    private lateinit var btnMouseMode: ImageButton
    private lateinit var ivCursor: ImageView
    private lateinit var cursorRipple: View
    private lateinit var cursorHoverRing: View
    private var progressAnimator: android.animation.ObjectAnimator? = null
    private var summarizePulseAnimator: android.animation.ObjectAnimator? = null
    private var hasStartedDeferredInit = false
    private var pendingValuePromptAfterSummary = false
    private lateinit var gameModeOverlay: FrameLayout
    private lateinit var tvGameModeStatus: TextView
    private lateinit var webViewContainer: View
    private lateinit var progressBar: ProgressBar
    private lateinit var tvInputHint: TextView
    private lateinit var bookmarkBar: View
    private lateinit var bookmarkBarContainer: LinearLayout
    private lateinit var btnFullscreen: ImageButton
    private lateinit var toolbarScroll: View
    private lateinit var toolbarContainer: View
    private lateinit var rootLayout: View
    private lateinit var customViewContainer: FrameLayout

    private var isGameModeActive = false
    private var mouseModeBeforeGameMode = true
    private var activeJoystickGameKey: Triple<String, String, Int>? = null
    private var isVoiceListening = false

    // Dedicated AI Summary Overlay Views
    private lateinit var summaryOverlayContainer: FrameLayout
    private lateinit var tvSummaryTitle: TextView
    private lateinit var tvAiQuotaStatus: TextView
    private lateinit var tvSummaryContent: TextView
    private lateinit var btnClaimGraceCredits: Button
    private lateinit var btnToggleEcoLite: Button
    private lateinit var btnSpeakSummary: Button
    private lateinit var btnShareSummaryQr: Button
    private lateinit var btnCopySummary: Button
    private lateinit var btnCloseSummary: Button
    private lateinit var btnCloseSummaryIcon: ImageButton
    private lateinit var etAskPageQuestion: EditText
    private lateinit var btnSendAskPage: Button
    private lateinit var btnQuickAskTakeaways: Button
    private lateinit var btnQuickAskFacts: Button
    private lateinit var btnQuickAskActions: Button
    private var lastExtractedPageText: String = ""
    private var aiRequestJob: Job? = null
    private var lastSummaryTier: com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier =
        com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier.TIER_1_PRIMARY_CLOUD
    private var ttsHelper: com.tdpham.navitvbrowser.util.TtsHelper? = null

    // Voice Overlay Views
    private lateinit var voiceOverlay: FrameLayout
    private lateinit var tvVoiceStatus: TextView
    private var speechRecognizer: SpeechRecognizer? = null

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var mainWebChromeClient: WebChromeClient? = null

    private var realBookmarks: List<BookmarkEntity> = emptyList()
    private var renderedBookmarkSnapshot: List<BookmarkEntity>? = null
    private var isShowingSuggestions = false
    private var globalFocusChangeListener: android.view.ViewTreeObserver.OnGlobalFocusChangeListener? = null
    private val activePopupWebViews = mutableSetOf<WebView>()
    private var hasAppliedProgressAdBlock = false
    private var lastNavBackState: Boolean? = null
    private var lastNavForwardState: Boolean? = null
    private var lastInactivityResetMs = 0L
    private lateinit var virtualCursor: VirtualCursorController
    private lateinit var historyRepo: HistoryRepository
    private lateinit var bookmarkRepo: BookmarkRepository
    private lateinit var readLaterRepo: ReadLaterRepository
    private lateinit var webViewMemoryManager: WebViewMemoryManager
    private var isWebViewInputFocused = false
    private var isFullscreenMode = false
    private var isDarkModeActive = false
    private var currentAppliedTheme: String = ""
    private val autoFullscreenRunnable = Runnable {
        if (!isFinishing && !isDestroyed && !isFullscreenMode &&
            !urlInput.hasFocus() &&
            !isViewInToolbarOrBookmarkBar(currentFocus) &&
            summaryOverlayContainer.visibility != View.VISIBLE &&
            voiceOverlay.visibility != View.VISIBLE &&
            customView == null
        ) {
            toggleFullscreen(enabled = true)
        }
    }
    private val autoFullscreenDelayMs = 4500L
    private var modeToast: Toast? = null
    private var isSwitchingMode = false

    private fun showModeNotice(message: String) {
        if (isFinishing || isDestroyed) return
        modeToast?.cancel()
        modeToast = Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT)
        modeToast?.show()
    }

    private fun isWebViewPackageAvailable(): Boolean {
        return try {
            WebViewCompat.getCurrentWebViewPackage(this) != null
        } catch (_: Exception) {
            true
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        currentAppliedTheme = AppPreferences.getAppTheme(this)
        super.onCreate(savedInstanceState)

        if (!isWebViewPackageAvailable()) {
            Toast.makeText(this, getString(R.string.error_webview_missing), Toast.LENGTH_LONG).show()
            finishSafely()
            return
        }

        try {
            setContentView(R.layout.activity_main)
        } catch (e: Exception) {
            FirebaseInitializer.recordException(e)
            val msg = e.message ?: ""
            if (msg.contains("WebView", ignoreCase = true) || msg.contains("Browser", ignoreCase = true)) {
                Toast.makeText(this, getString(R.string.error_webview_missing), Toast.LENGTH_LONG).show()
                finishSafely()
                return
            } else {
                // If it's not a clear WebView error, show a general error
                Toast.makeText(
                    this,
                    getString(R.string.error_generic_app, msg.ifBlank { getString(R.string.error_unknown) }),
                    Toast.LENGTH_LONG
                ).show()
                finishSafely()
                return
            }
        }
        applySmoothOpenTransition()

        val db = BrowserDatabase.getInstance(applicationContext)
        historyRepo = HistoryRepository(db.historyDao())
        bookmarkRepo = BookmarkRepository(db.bookmarkDao())
        readLaterRepo = ReadLaterRepository(db.readLaterDao())

        webView = findViewById(R.id.webView)
        webViewMemoryManager = WebViewMemoryManager(this, webView)
        urlInput = findViewById(R.id.urlInput)
        btnBack = findViewById(R.id.btnBack)
        btnForward = findViewById(R.id.btnForward)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnHome = findViewById(R.id.btnHome)
        btnBookmark = findViewById(R.id.btnBookmark)
        btnReadLater = findViewById(R.id.btnReadLater)
        btnShowBookmarks = findViewById(R.id.btnShowBookmarks)
        btnShowHistory = findViewById(R.id.btnShowHistory)
        btnDesktopMode = findViewById(R.id.btnDesktopMode)
        btnVoiceSearch = findViewById(R.id.btnVoiceSearch)
        btnSummarize = findViewById(R.id.btnSummarize)
        btnSettings = findViewById(R.id.btnSettings)
        btnGameMode = findViewById(R.id.btnGameMode)
        btnMouseMode = findViewById(R.id.btnMouseMode)
        ivCursor = findViewById(R.id.ivCursor)
        cursorRipple = findViewById(R.id.cursorRipple)
        cursorHoverRing = findViewById(R.id.cursorHoverRing)
        gameModeOverlay = findViewById(R.id.gameModeOverlay)
        tvGameModeStatus = findViewById(R.id.tvGameModeStatus)
        webViewContainer = findViewById(R.id.webViewContainer)
        progressBar = findViewById(R.id.progressBar)
        tvInputHint = findViewById(R.id.tvInputHint)
        bookmarkBar = findViewById(R.id.bookmarkBar)
        bookmarkBarContainer = findViewById(R.id.bookmarkBarContainer)
        btnFullscreen = findViewById(R.id.btnFullscreen)
        toolbarScroll = findViewById(R.id.toolbarScroll)
        toolbarContainer = findViewById(R.id.toolbarContainer)
        rootLayout = findViewById(R.id.rootLayout)
        customViewContainer = findViewById(R.id.customViewContainer)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            webView.defaultFocusHighlightEnabled = false
            webViewContainer.defaultFocusHighlightEnabled = false
            rootLayout.defaultFocusHighlightEnabled = false
        }

        // Summary Overlay
        summaryOverlayContainer = findViewById(R.id.summaryOverlayContainer)
        tvSummaryTitle = findViewById(R.id.tvSummaryTitle)
        tvAiQuotaStatus = findViewById(R.id.tvAiQuotaStatus)
        tvSummaryContent = findViewById(R.id.tvSummaryContent)
        btnClaimGraceCredits = findViewById(R.id.btnClaimGraceCredits)
        btnToggleEcoLite = findViewById(R.id.btnToggleEcoLite)
        btnSpeakSummary = findViewById(R.id.btnSpeakSummary)
        btnShareSummaryQr = findViewById(R.id.btnShareSummaryQr)
        btnCopySummary = findViewById(R.id.btnCopySummary)
        btnCloseSummary = findViewById(R.id.btnCloseSummary)
        btnCloseSummaryIcon = findViewById(R.id.btnCloseSummaryIcon)
        etAskPageQuestion = findViewById(R.id.etAskPageQuestion)
        btnSendAskPage = findViewById(R.id.btnSendAskPage)
        btnQuickAskTakeaways = findViewById(R.id.btnQuickAskTakeaways)
        btnQuickAskFacts = findViewById(R.id.btnQuickAskFacts)
        btnQuickAskActions = findViewById(R.id.btnQuickAskActions)

        listOf(
            btnQuickAskTakeaways,
            btnQuickAskFacts,
            btnQuickAskActions,
            btnSendAskPage
        ).forEach { FocusAnimationHelper.apply(it) }

        btnQuickAskTakeaways.setOnClickListener {
            askQuestionAboutCurrentPage(getString(R.string.ai_quick_ask_takeaways))
        }
        btnQuickAskFacts.setOnClickListener {
            askQuestionAboutCurrentPage(getString(R.string.ai_quick_ask_facts))
        }
        btnQuickAskActions.setOnClickListener {
            askQuestionAboutCurrentPage(getString(R.string.ai_quick_ask_actions))
        }
        btnSendAskPage.setOnClickListener {
            val q = etAskPageQuestion.text.toString().trim()
            if (q.isNotBlank()) {
                askQuestionAboutCurrentPage(q)
            }
        }
        etAskPageQuestion.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEND ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                val q = etAskPageQuestion.text.toString().trim()
                if (q.isNotBlank()) {
                    askQuestionAboutCurrentPage(q)
                }
                true
            } else {
                false
            }
        }

        btnToggleEcoLite.setOnClickListener {
            val nextEco = !com.tdpham.navitvbrowser.util.UsageQuotaManager.isEcoLiteMode(this)
            com.tdpham.navitvbrowser.util.UsageQuotaManager.setEcoLiteMode(this, nextEco)
            AiHelper.clearCache()
            refreshAiQuotaOverlayUi(lastSummaryTier)
        }

        btnClaimGraceCredits.setOnClickListener {
            if (com.tdpham.navitvbrowser.util.UsageQuotaManager.claimDailyGraceCredits(this)) {
                AiHelper.clearCache()
                FirebaseInitializer.logEvent("ai_grace_claimed")
                Toast.makeText(this, R.string.ai_grace_claimed_toast, Toast.LENGTH_SHORT).show()
                refreshAiQuotaOverlayUi(lastSummaryTier)
            }
        }

        ttsHelper = com.tdpham.navitvbrowser.util.TtsHelper(this) { speaking ->
            if (::btnSpeakSummary.isInitialized) {
                btnSpeakSummary.text = getString(
                    if (speaking) R.string.tts_stop_reading else R.string.tts_read_aloud
                )
            }
        }

        btnSpeakSummary.setOnClickListener {
            val text = tvSummaryContent.text.toString()
            if (text.isNotBlank()) {
                ttsHelper?.toggleSpeak(text)
            }
        }

        btnShareSummaryQr.setOnClickListener {
            com.tdpham.navitvbrowser.util.ShareHelper.showPageQrDialog(this, webView.url, webView.title)
        }

        btnCopySummary.setOnClickListener {
            val text = tvSummaryContent.text.toString()
            if (text.isNotBlank()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.ai_summary_heading), text))
                Toast.makeText(this, R.string.ai_summary_copied, Toast.LENGTH_SHORT).show()
            }
        }
        btnCloseSummary.setOnClickListener { closeSummaryOverlay() }
        btnCloseSummaryIcon.setOnClickListener { closeSummaryOverlay() }

        // Voice Overlay
        voiceOverlay = findViewById(R.id.voiceOverlay)
        tvVoiceStatus = findViewById(R.id.tvVoiceStatus)

        // Apply custom ad rules from already-loaded preferences without starting network/Firestore on frame 0
        EmbeddedAdBlocker.updateCustomRules(AppPreferences.getCustomAdRules(this))

        virtualCursor = VirtualCursorController(rootLayout, ivCursor, webView, cursorRipple, cursorHoverRing)
        virtualCursor.speedMultiplier = AppPreferences.getMouseSpeedMultiplier(this)
        virtualCursor.onCursorActivity = {
            if (isFullscreenMode && virtualCursor.hotspotY <= 12f) {
                toggleFullscreen(false)
            }
            resetInactivityTimer()
        }
        virtualCursor.onEscapeToToolbar = {
            if (isFullscreenMode) {
                toggleFullscreen(false)
            }
            urlInput.requestFocus()
        }

        webView.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(webView.windowToken, 0)
            }
        }

        configureWebView()
        setupNavigationButtons()
        setupToolbarButtons()
        setupFocusAnimations()
        setupBackHandler()
        updateInputHint()
        updateNavButtonsState()
        setupBookmarkBarFlow()
        setupQuotaLedgerFlow()
        setupBookmarkBarAutoHide()

        // Init Dark Mode from preferences without triggering a redundant SharedPreferences fsync on cold start
        isDarkModeActive = AppPreferences.isForceDarkModeEnabled(this)
        applyDarkMode(isDarkModeActive, showToast = false, persist = false)

        val recovering = recoverToHomepage
        recoverToHomepage = false
        val restoreUrl = savedInstanceState?.getString(KEY_SAVED_URL)
        when {
            recovering -> {
                val home = resolveHomepage()
                webView.loadUrl(home)
                if (isDashboardOrAssetUrl(home)) {
                    urlInput.setText("")
                } else {
                    urlInput.setText(home)
                }
            }
            !restoreUrl.isNullOrBlank() -> {
                webView.loadUrl(restoreUrl)
                if (isDashboardOrAssetUrl(restoreUrl)) {
                    urlInput.setText("")
                } else {
                    urlInput.setText(restoreUrl)
                }
            }
            else -> loadInitialUrl(intent)
        }
        setMouseMode(savedInstanceState?.getBoolean(KEY_MOUSE_MODE, true) ?: true)

        webView.post {
            if (virtualCursor.isEnabled && !urlInput.hasFocus()) {
                webView.requestFocus()
            }
        }

        applyInterfaceTheme()
        scheduleDeferredStartupWork()
    }

    /**
     * Defers non-critical launch bookkeeping, Crashlytics metadata, and optional cloud sync
     * until after the first frame settles so low-end 32-bit TV boxes do not experience
     * cold-start CPU / eMMC fsync / SQLite contention during Chromium & Mali initialization.
     */
    private fun scheduleDeferredStartupWork() {
        window.decorView.post {
            if (isFinishing || isDestroyed) return@post
            lifecycleScope.launch {
                delay(1_500L)
                if (isFinishing || isDestroyed) return@launch
                withContext(Dispatchers.IO) {
                    val appCtx = applicationContext
                    if (!AppPreferences.isOnboardingComplete(appCtx)) {
                        AppPreferences.setOnboardingComplete(appCtx, true)
                    }
                    com.tdpham.navitvbrowser.util.DonationManager.initOrRecordLaunch(appCtx)
                    EngagementHelper.recordLaunch(appCtx)
                    recordCrashlyticsRuntimeMetadata(appCtx)
                }

                delay(2_000L)
                if (isFinishing || isDestroyed) return@launch
                hasStartedDeferredInit = true
                com.tdpham.navitvbrowser.util.UsageQuotaManager.startRealtimeSync(applicationContext)
                launch(Dispatchers.IO) {
                    BookmarkSyncManager.syncBookmarks(applicationContext, bookmarkRepo)
                }

                delay(1_000L)
                if (!isFinishing && !isDestroyed &&
                    customView == null &&
                    summaryOverlayContainer.visibility != View.VISIBLE &&
                    voiceOverlay.visibility != View.VISIBLE
                ) {
                    SmartPromptHelper.maybeShowNextPrompt(this@MainActivity)
                }
            }
        }
    }

    private fun recordCrashlyticsRuntimeMetadata(appCtx: Context) {
        runCatching {
            val crashlytics = FirebaseCrashlytics.getInstance()
            val wvPkg = WebViewCompat.getCurrentWebViewPackage(appCtx)
            crashlytics.setCustomKey("webview_version", wvPkg?.versionName ?: "unknown")
            crashlytics.setCustomKey("is_low_ram", webViewMemoryManager.isLowRamDevice)
            crashlytics.setCustomKey("force_dark", isDarkModeActive)
        }
    }

    private fun closeSummaryOverlay() {
        aiRequestJob?.cancel()
        setSummarizeLoading(false)
        ttsHelper?.stop()
        val shouldPrompt = pendingValuePromptAfterSummary
        pendingValuePromptAfterSummary = false

        val onClosed = {
            summaryOverlayContainer.visibility = View.GONE
            webView.requestFocus()
            if (shouldPrompt && !isFinishing && !isDestroyed && !isFullscreenMode && customView == null) {
                handler.postDelayed({
                    if (!isFinishing && !isDestroyed &&
                        summaryOverlayContainer.visibility != View.VISIBLE &&
                        voiceOverlay.visibility != View.VISIBLE &&
                        customView == null
                    ) {
                        SmartPromptHelper.maybeShowRatingAtValueMoment(this@MainActivity)
                    }
                }, 450L)
            }
        }

        val card = summaryOverlayContainer.findViewById<View>(R.id.cardSummary)
        if (card != null && summaryOverlayContainer.visibility == View.VISIBLE) {
            card.animate().cancel()
            card.animate()
                .alpha(0f)
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(140L)
                .withEndAction {
                    card.alpha = 1f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    onClosed()
                }
                .start()
        } else {
            onClosed()
        }
    }

    private fun setSummarizeLoading(loading: Boolean) {
        if (!::btnSummarize.isInitialized) return
        summarizePulseAnimator?.cancel()
        summarizePulseAnimator = null
        if (loading) {
            summarizePulseAnimator = android.animation.ObjectAnimator.ofFloat(
                btnSummarize, View.ALPHA, 1f, 0.42f
            ).apply {
                duration = 550L
                repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
                start()
            }
        } else {
            btnSummarize.alpha = 1f
        }
    }

    private fun applyInterfaceTheme() {
        val isLight = ThemeHelper.isLightTheme(this)
        rootLayout.setBackgroundResource(ThemeHelper.getScreenBackground(this))
        toolbarScroll.setBackgroundResource(ThemeHelper.getToolbarBackground(this))
        bookmarkBar.setBackgroundResource(ThemeHelper.getToolbarBackground(this))
        bookmarkBarContainer.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        if (::webViewContainer.isInitialized) {
            webViewContainer.setBackgroundResource(if (isLight) R.drawable.bg_webview_frame_light else R.drawable.bg_webview_frame)
        }
        urlInput.setBackgroundResource(ThemeHelper.getUrlBarBackground(this))
        urlInput.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        urlInput.setHintTextColor(ThemeHelper.getTextSecondaryColor(this))
        tvInputHint.setBackgroundResource(if (isLight) R.drawable.bg_input_hint_light else R.drawable.bg_input_hint)
        tvInputHint.setTextColor(ThemeHelper.getTextSecondaryColor(this))

        val btnBg = ThemeHelper.getToolbarButtonBackground(this)
        val iconTint = ColorStateList.valueOf(ThemeHelper.getTextPrimaryColor(this))
        val accentColor = ThemeHelper.getAccentColor(this)

        fun styleToolbarElements(parent: View) {
            if (parent is ViewGroup) {
                for (i in 0 until parent.childCount) {
                    when (val child = parent.getChildAt(i)) {
                        is ImageButton -> {
                            child.setBackgroundResource(btnBg)
                            when {
                                child.id == R.id.btnGameMode && isGameModeActive -> {
                                    child.imageTintList = ColorStateList.valueOf(accentColor)
                                }
                                child.id == R.id.btnMouseMode && ::virtualCursor.isInitialized && virtualCursor.isEnabled -> {
                                    child.imageTintList = ColorStateList.valueOf(accentColor)
                                }
                                child.id == R.id.btnDesktopMode && isCurrentPageDesktopMode() -> {
                                    child.imageTintList = ColorStateList.valueOf(accentColor)
                                }
                                child.id == R.id.btnBookmark && isCurrentPageBookmarked() -> {
                                    child.imageTintList = ColorStateList.valueOf(accentColor)
                                }
                                else -> {
                                    child.imageTintList = iconTint
                                }
                            }
                        }
                        is Button -> {
                            child.setBackgroundResource(btnBg)
                            child.setTextColor(ThemeHelper.getTextPrimaryColor(this))
                        }
                        is ViewGroup -> styleToolbarElements(child)
                    }
                }
            }
        }
        styleToolbarElements(toolbarContainer)

        for (i in 0 until bookmarkBarContainer.childCount) {
            val chip = bookmarkBarContainer.getChildAt(i)
            chip.setBackgroundResource(ThemeHelper.getFocusableItemBackground(this))
            chip.findViewById<TextView>(R.id.tvChipTitle)?.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        }

        summaryOverlayContainer.findViewById<View>(R.id.cardSummary)?.setBackgroundResource(ThemeHelper.getOverlayCardBackground(this))
        tvSummaryTitle.setTextColor(accentColor)
        tvAiQuotaStatus.setTextColor(ThemeHelper.getTextSecondaryColor(this))
        tvSummaryContent.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        etAskPageQuestion.setBackgroundResource(ThemeHelper.getUrlBarBackground(this))
        etAskPageQuestion.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        etAskPageQuestion.setHintTextColor(ThemeHelper.getTextSecondaryColor(this))
        listOf(btnQuickAskTakeaways, btnQuickAskFacts, btnQuickAskActions, btnSendAskPage).forEach { btn ->
            btn.setBackgroundResource(btnBg)
            btn.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        }
        voiceOverlay.setBackgroundResource(ThemeHelper.getOverlayCardBackground(this))
        tvVoiceStatus.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        gameModeOverlay.setBackgroundResource(if (isLight) R.drawable.bg_input_hint_light else R.drawable.bg_input_hint)
        tvGameModeStatus.setTextColor(accentColor)
        btnClaimGraceCredits.setBackgroundResource(btnBg)
        btnClaimGraceCredits.setTextColor(accentColor)
        btnToggleEcoLite.setBackgroundResource(btnBg)
        btnToggleEcoLite.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        btnSpeakSummary.setBackgroundResource(btnBg)
        btnSpeakSummary.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        btnShareSummaryQr.setBackgroundResource(btnBg)
        btnShareSummaryQr.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        btnCopySummary.setBackgroundResource(btnBg)
        btnCopySummary.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        btnCloseSummary.setBackgroundResource(btnBg)
        btnCloseSummary.setTextColor(ThemeHelper.getTextPrimaryColor(this))
        btnCloseSummaryIcon.setBackgroundResource(btnBg)
        btnCloseSummaryIcon.imageTintList = iconTint

        // Ensure dashboard.html reflects the active theme when already loaded
        if (!webView.url.isNullOrBlank()) {
            webView.evaluateJavascript("if (typeof applyTheme === 'function') { applyTheme($isLight); }", null)
        }
    }

    override fun onResume() {
        super.onResume()
        val latestTheme = AppPreferences.getAppTheme(this)
        if (currentAppliedTheme.isNotEmpty() && latestTheme != currentAppliedTheme) {
            currentAppliedTheme = latestTheme
            recreateSafely()
            return
        }
        if (::virtualCursor.isInitialized) {
            virtualCursor.speedMultiplier = AppPreferences.getMouseSpeedMultiplier(this)
        }
        // Keep the toolbar toggle in sync with the Settings switch without redundant prefs writes.
        if (::webView.isInitialized) {
            val darkPref = AppPreferences.isForceDarkModeEnabled(this)
            if (darkPref != isDarkModeActive) {
                applyDarkMode(darkPref, showToast = false, persist = false)
            }
        }
        if (::webViewMemoryManager.isInitialized) {
            webViewMemoryManager.onResume()
        } else if (::webView.isInitialized) {
            webView.onResume()
        }
        resetInactivityTimer(force = true)
        if (hasStartedDeferredInit) {
            com.tdpham.navitvbrowser.util.UsageQuotaManager.startRealtimeSync(applicationContext)
        }
    }

    override fun onPause() {
        if (::virtualCursor.isInitialized) {
            virtualCursor.onPause()
        }
        if (::webViewMemoryManager.isInitialized) {
            webViewMemoryManager.onPause()
        } else if (::webView.isInitialized) {
            webView.onPause()
        }
        handler.removeCallbacks(autoFullscreenRunnable)
        super.onPause()
    }

    override fun onStop() {
        ttsHelper?.stop()
        if (customView != null) {
            try {
                mainWebChromeClient?.onHideCustomView()
            } catch (_: Exception) {
                try {
                    customViewCallback?.onCustomViewHidden()
                    if (::customViewContainer.isInitialized) {
                        customViewContainer.removeView(customView)
                        customViewContainer.visibility = View.GONE
                    }
                    if (::webViewContainer.isInitialized) {
                        webViewContainer.visibility = View.VISIBLE
                    }
                    if (::toolbarScroll.isInitialized) {
                        toolbarScroll.visibility = if (isFullscreenMode) View.GONE else View.VISIBLE
                    }
                    customView = null
                    customViewCallback = null
                } catch (_: Exception) {}
            }
        }
        if (::webView.isInitialized &&
            com.tdpham.navitvbrowser.util.WebViewCacheManager.consumePendingDiskCacheFlush(applicationContext)
        ) {
            try {
                webView.clearCache(true)
            } catch (_: Exception) {}
        }
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Note: webViewMemoryManager registers itself as ComponentCallbacks2 so it receives onTrimMemory directly
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUrlIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webView.isInitialized) {
            val currentUrl = webView.url
            if (!currentUrl.isNullOrBlank()) {
                outState.putString(KEY_SAVED_URL, currentUrl)
            }
        }
        if (::virtualCursor.isInitialized) {
            outState.putBoolean(KEY_MOUSE_MODE, virtualCursor.isEnabled)
        }
    }

    override fun onDestroy() {
        com.tdpham.navitvbrowser.util.UsageQuotaManager.stopRealtimeSync()
        handler.removeCallbacksAndMessages(null)
        modeToast?.cancel()
        modeToast = null
        globalFocusChangeListener?.let { listener ->
            try {
                val vto = window?.decorView?.viewTreeObserver
                if (vto != null && vto.isAlive) {
                    vto.removeOnGlobalFocusChangeListener(listener)
                }
            } catch (_: Exception) {}
            globalFocusChangeListener = null
        }
        progressAnimator?.cancel()
        progressAnimator = null
        summarizePulseAnimator?.cancel()
        summarizePulseAnimator = null
        if (::voiceOverlay.isInitialized) {
            voiceOverlay.animate().cancel()
        }
        if (::tvInputHint.isInitialized) {
            tvInputHint.animate().cancel()
        }
        if (::toolbarScroll.isInitialized) {
            toolbarScroll.animate().cancel()
        }
        if (::progressBar.isInitialized) {
            progressBar.animate().cancel()
        }
        if (::bookmarkBar.isInitialized) {
            bookmarkBar.animate().cancel()
        }
        if (::gameModeOverlay.isInitialized) {
            gameModeOverlay.animate().cancel()
        }
        if (::summaryOverlayContainer.isInitialized) {
            summaryOverlayContainer.findViewById<View>(R.id.cardSummary)?.animate()?.cancel()
        }
        if (::tvInputHint.isInitialized) {
            tvInputHint.removeCallbacks(hideInputHintRunnable)
        }
        autocompleteJob?.cancel()
        aiRequestJob?.cancel()
        if (::virtualCursor.isInitialized) {
            virtualCursor.onDestroy()
        }
        ttsHelper?.shutdown()
        ttsHelper = null
        try {
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (_: Exception) {}

        val lingeringPopups = activePopupWebViews.toList()
        activePopupWebViews.clear()
        lingeringPopups.forEach { popup ->
            try {
                popup.stopLoading()
                popup.webViewClient = WebViewClient()
                popup.destroy()
            } catch (_: Exception) {}
        }

        if (::webViewMemoryManager.isInitialized) {
            webViewMemoryManager.destroy()
        } else if (::webView.isInitialized) {
            webView.removeJavascriptInterface("AndroidApp")
            webView.loadUrl("about:blank")
            webView.stopLoading()
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.destroy()
        }
        super.onDestroy()
    }

    @Suppress("RestrictedApi")
    @SuppressLint("GestureBackNavigation")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        resetInactivityTimer()

        // 1. Dedicated Game Mode handling for TV gamers
        if (isGameModeActive) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    toggleGameMode(false)
                }
                return true
            }
            if (dispatchGameKeyEvent(event)) {
                return true
            }
        }
        
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    val cursorAtTopEdge = !virtualCursor.isEnabled || virtualCursor.hotspotY <= 18f
                    if (isFullscreenMode && cursorAtTopEdge) {
                        toggleFullscreen(false)
                        urlInput.requestFocus()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MENU -> {
                    if (isFullscreenMode) {
                        toggleFullscreen(false)
                    }
                    urlInput.requestFocus()
                    urlInput.selectAll()
                    return true
                }
            }
        }

        val isOverlayActive = (summaryOverlayContainer.visibility == View.VISIBLE) || (voiceOverlay.visibility == View.VISIBLE)
        val isEditingUrl = urlInput.hasFocus()
        val isFocusedOnToolbar = isViewInToolbarOrBookmarkBar(currentFocus) && !webView.hasFocus()

        // While a page video is shown fullscreen, keys must reach the player controls, not the pointer.
        val isCustomViewShown = customView != null

        if (virtualCursor.isEnabled && !isOverlayActive && !isEditingUrl && !isFocusedOnToolbar && !isCustomViewShown) {
            if (!webView.hasFocus()) {
                webView.requestFocus()
            }
            if (virtualCursor.handleKey(event)) {
                return true
            }
            // Consume navigation keys so they never leak into WebView.dispatchKeyEvent
            // which triggers synchronous InputManagerGlobal lookups in Chromium on the UI thread
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER -> return true
            }
        } else if (!isOverlayActive && !isEditingUrl && !isFocusedOnToolbar && !isCustomViewShown && webView.hasFocus() &&
            event.action == KeyEvent.ACTION_DOWN && (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)
        ) {
            // Smooth accelerated scrolling when holding D-pad in spatial navigation mode
            val holdDurationMs = (event.eventTime - event.downTime).coerceAtLeast(0)
            if (event.repeatCount > 1 || holdDurationMs > 280L) {
                val scrollMultiplier = (1.5f + (holdDurationMs / 250f)).coerceIn(1.5f, 6.0f)
                val deltaY = (if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 45f else -45f) * scrollMultiplier
                webView.scrollBy(0, deltaY.toInt())
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun dispatchGameKeyEvent(event: KeyEvent): Boolean {
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val (code, key, keyCodeNum) = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Triple("ArrowUp", "ArrowUp", 38)
            KeyEvent.KEYCODE_DPAD_DOWN -> Triple("ArrowDown", "ArrowDown", 40)
            KeyEvent.KEYCODE_DPAD_LEFT -> Triple("ArrowLeft", "ArrowLeft", 37)
            KeyEvent.KEYCODE_DPAD_RIGHT -> Triple("ArrowRight", "ArrowRight", 39)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> Triple("Enter", "Enter", 13)
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_Y -> Triple("Space", " ", 32)
            KeyEvent.KEYCODE_BUTTON_X -> Triple("KeyZ", "z", 90)
            KeyEvent.KEYCODE_BUTTON_B -> Triple("KeyX", "x", 88)
            else -> return false
        }

        // 1. Dispatch directly to Android WebView
        webView.dispatchKeyEvent(event)

        // 2. Dispatch synthetic JS KeyboardEvent for canvas/HTML5 games that listen on window or document
        val js = "if (window.__tvnavSendGameKey) window.__tvnavSendGameKey('$code', '$key', $keyCodeNum, $isDown);"
        webView.evaluateJavascript(js, null)
        return true
    }

    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onKeyLongPress(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            val homepage = resolveHomepage()
            if (webView.url != homepage) {
                webView.loadUrl(homepage)
                Toast.makeText(this, getString(R.string.nav_returning_home), Toast.LENGTH_SHORT).show()
            }
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        resetInactivityTimer()
        if (InputHelper.isMouseEvent(event)) {
            virtualCursor.hideForPhysicalPointer()
            if (tvInputHint.visibility != View.VISIBLE || tvInputHint.text != getString(R.string.input_hint_mouse)) {
                showInputHint(getString(R.string.input_hint_mouse), 2500L)
            }
            if (webView.dispatchGenericMotionEvent(event)) return true
        } else if (event.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            if (isGameModeActive) {
                // Analog stick in Game Mode maps to Arrow keys (emitting keydown on press/switch and keyup on release)
                val absX = Math.abs(x)
                val absY = Math.abs(y)
                if (absX > 0.35f || absY > 0.35f) {
                    val nextKey = if (absX > absY) {
                        if (x > 0) Triple("ArrowRight", "ArrowRight", 39) else Triple("ArrowLeft", "ArrowLeft", 37)
                    } else {
                        if (y > 0) Triple("ArrowDown", "ArrowDown", 40) else Triple("ArrowUp", "ArrowUp", 38)
                    }
                    if (activeJoystickGameKey != nextKey) {
                        activeJoystickGameKey?.let { prev ->
                            webView.evaluateJavascript(
                                "if (window.__tvnavSendGameKey) window.__tvnavSendGameKey('${prev.first}', '${prev.second}', ${prev.third}, false);",
                                null
                            )
                        }
                        activeJoystickGameKey = nextKey
                        webView.evaluateJavascript(
                            "if (window.__tvnavSendGameKey) window.__tvnavSendGameKey('${nextKey.first}', '${nextKey.second}', ${nextKey.third}, true);",
                            null
                        )
                    }
                    return true
                } else {
                    activeJoystickGameKey?.let { prev ->
                        activeJoystickGameKey = null
                        webView.evaluateJavascript(
                            "if (window.__tvnavSendGameKey) window.__tvnavSendGameKey('${prev.first}', '${prev.second}', ${prev.third}, false);",
                            null
                        )
                    }
                    return true
                }
            } else if (virtualCursor.isEnabled) {
                virtualCursor.setJoystick(x, y)
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        resetInactivityTimer()
        if (::virtualCursor.isInitialized && !virtualCursor.isDispatchingSyntheticEvent && InputHelper.isTouchEvent(event)) {
            virtualCursor.hideForPhysicalPointer()
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                showInputHint(getString(R.string.input_hint_touch), 2200L)
            }
        }
        return super.dispatchTouchEvent(event)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        webView.addJavascriptInterface(WebAppInterface(), "AndroidApp")
        settings.domStorageEnabled = true
        @Suppress("DEPRECATION")
        settings.databaseEnabled = true
        // Bundled file:///android_asset/ stays accessible with allowFileAccess = false, while local filesystem file:// is hardened
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        // Prevent low-RAM 32-bit Mali TVs from auto-playing multiple desktop videos concurrently
        settings.mediaPlaybackRequiresUserGesture = webViewMemoryManager.isLowRamDevice
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.setSupportZoom(true)
        settings.setNeedInitialFocus(true)
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            settings.safeBrowsingEnabled = RemoteConfigHelper.isSafeBrowsingEnabled()
        }
        settings.userAgentString =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE)) {
            runCatching {
                WebViewCompat.setWebViewRenderProcessClient(
                    webView,
                    object : WebViewRenderProcessClient() {
                        override fun onRenderProcessUnresponsive(
                            view: WebView,
                            renderer: WebViewRenderProcess?
                        ) {
                            val host = UrlUtils.hostOf(view.url.orEmpty())
                            runCatching {
                                FirebaseCrashlytics.getInstance().log("WebView renderer unresponsive on host=$host")
                                FirebaseInitializer.logEvent("webview_renderer_unresponsive", mapOf("host" to host))
                            }
                            // Recover cleanly if a heavy desktop page locks up the 32-bit renderer
                            if (!isFinishing && !isDestroyed) {
                                runCatching { renderer?.terminate() }
                            }
                        }

                        override fun onRenderProcessResponsive(
                            view: WebView,
                            renderer: WebViewRenderProcess?
                        ) {
                            // Renderer recovered on its own.
                        }
                    }
                )
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                val fullUrl = uri.toString()
                if (scheme == "file") {
                    // Only permit bundled app assets; block arbitrary local filesystem file:// navigation
                    return !fullUrl.startsWith(TRUSTED_ASSET_PREFIX)
                }
                if (scheme == "javascript" || scheme == "data" || scheme == "blob") {
                    return false
                }
                if (scheme != "http" && scheme != "https" && scheme != "about") {
                    try {
                        val intent = Intent.parseUri(fullUrl, Intent.URI_INTENT_SCHEME)
                        if (intent != null) {
                            intent.addCategory(Intent.CATEGORY_BROWSABLE)
                            intent.component = null
                            intent.selector = null
                            val grantMask = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                            intent.flags = intent.flags and grantMask.inv()
                            try {
                                startActivity(intent)
                                return true
                            } catch (_: Exception) {
                                val fallback = intent.getStringExtra("browser_fallback_url")?.trim().orEmpty()
                                if (fallback.startsWith("http://", ignoreCase = true) ||
                                    fallback.startsWith("https://", ignoreCase = true)
                                ) {
                                    view?.loadUrl(fallback)
                                }
                                return true
                            }
                        }
                    } catch (_: Exception) {
                        return true
                    }
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest
            ): WebResourceResponse? {
                if (AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                    EmbeddedAdBlocker.shouldBlockRequest(request)
                ) {
                    return EmbeddedAdBlocker.blockedResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            @RequiresApi(android.os.Build.VERSION_CODES.O)
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // Without this override a renderer crash/OOM-kill (common on low-RAM TVs) takes down the whole app.
                runCatching {
                    FirebaseCrashlytics.getInstance().log(
                        "WebView renderer gone (didCrash=${detail?.didCrash()}, priority=${detail?.rendererPriorityAtExit()})"
                    )
                }
                recoverToHomepage = true
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) recreateSafely()
                }
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                com.tdpham.navitvbrowser.util.SiteActivityTracker.recordVisit(applicationContext, url)
                progressBar.isVisible = true
                progressBar.progress = 0
                isWebViewInputFocused = false
                lastExtractedPageText = ""
                aiRequestJob?.cancel()
                setSummarizeLoading(false)
                virtualCursor.setHoveringInteractive(false)

                val urlStr = url.orEmpty()
                syncUrlBar(urlStr)
                val host = UrlUtils.hostOf(urlStr)
                if (host.isNotBlank() && !isDashboardOrAssetUrl(urlStr)) {
                    val savedZoom = AppPreferences.getSiteTextZoom(this@MainActivity, host)
                    view?.settings?.textZoom = savedZoom
                    val wantDesktop = AppPreferences.getSiteDesktopMode(this@MainActivity, host)
                    applySiteDesktopSetting(wantDesktop)
                    runCatching {
                        val crashlytics = FirebaseCrashlytics.getInstance()
                        crashlytics.setCustomKey("current_host", host)
                        crashlytics.setCustomKey("desktop_mode", wantDesktop)
                    }
                } else {
                    view?.settings?.textZoom = 100
                    applySiteDesktopSetting(true)
                    runCatching {
                        FirebaseCrashlytics.getInstance().setCustomKey("current_host", "dashboard")
                    }
                }
                updateBookmarkButtonState(urlStr)
                
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
                if (view != null) {
                    imm.hideSoftInputFromWindow(view.windowToken, 0)
                }

                if (isGameModeActive) {
                    toggleGameMode(false)
                }
                setGameModeButtonVisible(false)

                hasAppliedProgressAdBlock = false
                injectFocusStyle(view)
                injectGameModeBridge(view)
                updateNavButtonsState()

                if (AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity)) {
                    view?.let { EmbeddedAdBlocker.applyDomCleanup(it) }
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (isFinishing || isDestroyed) return
                val urlStr = url.orEmpty()
                syncUrlBar(urlStr)
                updateNavButtonsState()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (isFinishing || isDestroyed) return
                progressBar.isVisible = false
                injectFocusStyle(view)
                injectGameModeBridge(view)
                val pageUrlStr = url.orEmpty()
                if (AppPreferences.isForceDarkModeEnabled(this@MainActivity) &&
                    !isDashboardOrAssetUrl(pageUrlStr) &&
                    !WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
                ) {
                    injectDarkMode(view)
                } else {
                    view?.evaluateJavascript(darkModeScript(false), null)
                }
                val isLight = ThemeHelper.isLightTheme(this@MainActivity)
                view?.evaluateJavascript("if (typeof applyTheme === 'function') { applyTheme($isLight); }", null)
                injectInputFocusListeners(view)

                // Only move focus to WebView if the user is NOT currently navigating the toolbar
                if (!isViewInToolbarOrBookmarkBar(currentFocus)) {
                    view?.requestFocus()
                }

                virtualCursor.showIfEnabled()
                updateGameModeAvailability(url)
                updateBookmarkButtonState(pageUrlStr)
                if (::webViewMemoryManager.isInitialized) {
                    webViewMemoryManager.optimizeOnNavigation()
                }
                updateNavButtonsState()
                if (!UrlUtils.isBrowsableUrl(pageUrlStr)) return
                syncUrlBar(pageUrlStr)
                if (AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity)) {
                    view?.let { EmbeddedAdBlocker.applyDomCleanup(it) }
                }
                val title = view?.title
                val pageUrl = url
                if (!title.isNullOrBlank() && pageUrl != null && !isDashboardOrAssetUrl(pageUrlStr)) {
                    com.tdpham.navitvbrowser.util.SiteActivityTracker.recordVisit(applicationContext, pageUrl)
                    EngagementHelper.recordPageLoaded(this@MainActivity)
                    lifecycleScope.launch(Dispatchers.IO) {
                        historyRepo.addToHistory(title = title, url = pageUrl)
                    }
                    FirebaseInitializer.logEvent("page_view", mapOf("host" to UrlUtils.hostOf(pageUrl)))
                }
                updateNavButtonsState()
            }
        }

        val chromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                if (resultMsg == null || isFinishing || isDestroyed) return false
                // Block non-user-initiated popups when AdBlocker is enabled
                if (!isUserGesture && AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity)) {
                    return false
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                // Cap concurrent detached popup WebViews so rapid popups cannot exhaust 32-bit renderer/GPU RAM
                while (activePopupWebViews.size >= MAX_POPUP_WEBVIEWS) {
                    val oldest = activePopupWebViews.firstOrNull() ?: break
                    activePopupWebViews.remove(oldest)
                    try {
                        oldest.stopLoading()
                        oldest.webViewClient = WebViewClient()
                        oldest.destroy()
                    } catch (_: Exception) {}
                }
                val tempWebView = WebView(this@MainActivity).apply {
                    settings.javaScriptEnabled = false
                    settings.mediaPlaybackRequiresUserGesture = true
                }
                activePopupWebViews.add(tempWebView)
                var destroyed = false
                var timeoutRunnable: Runnable? = null
                fun cleanupTempWebView() {
                    if (destroyed) return
                    destroyed = true
                    timeoutRunnable?.let { handler.removeCallbacks(it) }
                    timeoutRunnable = null
                    activePopupWebViews.remove(tempWebView)
                    try {
                        tempWebView.stopLoading()
                        tempWebView.webViewClient = WebViewClient()
                        tempWebView.destroy()
                    } catch (_: Exception) {}
                }
                // Guarantee cleanup even if the popup fails to trigger a top-level redirect
                val cleanupTask = Runnable { cleanupTempWebView() }
                timeoutRunnable = cleanupTask
                handler.postDelayed(cleanupTask, 5000L)

                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(popupView: WebView?, request: WebResourceRequest?): Boolean {
                        val targetUrl = request?.url?.toString().orEmpty()
                        val isHttpOrHttps = targetUrl.startsWith("http://", ignoreCase = true) ||
                            targetUrl.startsWith("https://", ignoreCase = true)
                        if (isHttpOrHttps && !isFinishing && !isDestroyed) {
                            val blockedByAdBlock = AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                                EmbeddedAdBlocker.shouldBlockUrl(targetUrl)
                            if (!blockedByAdBlock) {
                                webView.loadUrl(targetUrl)
                            }
                        }
                        cleanupTempWebView()
                        return true
                    }

                    override fun onPageStarted(popupView: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        val targetUrl = url.orEmpty()
                        if (targetUrl.isNotBlank() && targetUrl != "about:blank") {
                            val isHttpOrHttps = targetUrl.startsWith("http://", ignoreCase = true) ||
                                targetUrl.startsWith("https://", ignoreCase = true)
                            if (isHttpOrHttps && !isFinishing && !isDestroyed &&
                                !(AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) && EmbeddedAdBlocker.shouldBlockUrl(targetUrl))
                            ) {
                                webView.loadUrl(targetUrl)
                            }
                            cleanupTempWebView()
                        }
                    }
                }
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    onHideCustomView()
                    return
                }
                customView = view
                customViewCallback = callback
                if (view != null) {
                    customViewContainer.addView(view)
                }
                customViewContainer.visibility = View.VISIBLE
                toolbarScroll.animate().cancel()
                toolbarScroll.visibility = View.GONE
                bookmarkBar.visibility = View.GONE
                webViewContainer.visibility = View.GONE
                virtualCursor.hideForPhysicalPointer()
                ivCursor.visibility = View.GONE
            }

            override fun onHideCustomView() {
                if (customView == null) return
                customViewContainer.removeView(customView)
                customView = null
                customViewContainer.visibility = View.GONE
                toolbarScroll.animate().cancel()
                toolbarScroll.alpha = 1f
                toolbarScroll.translationY = 0f
                toolbarScroll.visibility = if (isFullscreenMode) View.GONE else View.VISIBLE
                webViewContainer.visibility = View.VISIBLE
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                virtualCursor.showIfEnabled()
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99) {
                    if (!progressBar.isVisible) {
                        progressBar.animate().cancel()
                        progressBar.alpha = 1f
                        progressBar.progress = 0
                        progressBar.isVisible = true
                    }
                    if (newProgress > progressBar.progress) {
                        progressAnimator?.cancel()
                        progressAnimator = android.animation.ObjectAnimator.ofInt(
                            progressBar, "progress", progressBar.progress, newProgress
                        ).apply {
                            duration = 150L
                            interpolator = android.view.animation.DecelerateInterpolator()
                            start()
                        }
                    }
                } else if (newProgress >= 100 && progressBar.isVisible) {
                    progressAnimator?.cancel()
                    progressBar.progress = 100
                    progressBar.animate()
                        .alpha(0f)
                        .setDuration(220L)
                        .withEndAction {
                            progressBar.isVisible = false
                            progressBar.alpha = 1f
                            progressBar.progress = 0
                        }
                        .start()
                    updateNavButtonsState()
                }

                if (!hasAppliedProgressAdBlock && newProgress >= 30 && AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity)) {
                    hasAppliedProgressAdBlock = true
                    view?.let { EmbeddedAdBlocker.applyDomCleanup(it) }
                }
            }
        }
        mainWebChromeClient = chromeClient
        webView.webChromeClient = chromeClient

        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (url.isNullOrBlank()) return@setDownloadListener
            val isHttp = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
            if (!isHttp) {
                Toast.makeText(this@MainActivity, getString(R.string.error_generic_app, url.take(32)), Toast.LENGTH_SHORT).show()
                return@setDownloadListener
            }
            try {
                val fileName = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimetype)
                val request = android.app.DownloadManager.Request(android.net.Uri.parse(url)).apply {
                    if (!mimetype.isNullOrBlank()) setMimeType(mimetype)
                    if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                    android.webkit.CookieManager.getInstance().getCookie(url)?.let { cookie ->
                        addRequestHeader("cookie", cookie)
                    }
                    setDescription(getString(R.string.app_name))
                    setTitle(fileName)
                    setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, fileName)
                }
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                dm.enqueue(request)
                Toast.makeText(this@MainActivity, fileName, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                } catch (e: Exception) {
                    Toast.makeText(
                        this@MainActivity,
                        getString(
                            R.string.error_generic_app,
                            e.message?.takeIf { it.isNotBlank() } ?: getString(R.string.error_download_failed)
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun setupNavigationButtons() {
        btnFullscreen.setOnClickListener { toggleFullscreen(!isFullscreenMode) }
        btnVoiceSearch.setOnClickListener { startVoiceControl() }
        btnSummarize.setOnClickListener { onSummarizeClicked() }
        btnDesktopMode.setOnClickListener { toggleDesktopMode() }
        btnDesktopMode.setOnLongClickListener {
            cycleSiteTextZoom()
            true
        }
        btnGameMode.setOnClickListener { toggleGameMode() }
        btnMouseMode.setOnClickListener {
            val nextState = !virtualCursor.isEnabled
            setMouseMode(nextState)
            showModeNotice(getString(if (nextState) R.string.mode_virtual_mouse else R.string.mode_dpad))
        }

        btnBack.setOnClickListener {
            if (webView.canGoBack()) webView.goBack()
        }
        btnForward.setOnClickListener {
            if (webView.canGoForward()) webView.goForward()
        }
        btnRefresh.setOnClickListener { webView.reload() }
        btnRefresh.setOnLongClickListener {
            com.tdpham.navitvbrowser.util.ShareHelper.showPageQrDialog(this, webView.url, webView.title)
            true
        }
        btnHome.setOnClickListener {
            val home = resolveHomepage()
            webView.loadUrl(home)
            if (isDashboardOrAssetUrl(home)) {
                urlInput.setText("")
            } else {
                urlInput.setText(home)
            }
        }
        btnReadLater.setOnClickListener {
            startActivity(Intent(this, ReadLaterActivity::class.java))
        }
        btnReadLater.setOnLongClickListener {
            saveCurrentPageForOfflineReading()
            true
        }
        btnBookmark.setOnClickListener {
            val url = (webView.url ?: urlInput.text.toString()).trim()
            if (!UrlUtils.isBrowsableUrl(url) || isDashboardOrAssetUrl(url)) return@setOnClickListener
            val title = webView.title.orEmpty().ifBlank { url }
            lifecycleScope.launch {
                val added = withContext(Dispatchers.IO) {
                    bookmarkRepo.addBookmark(title = title, url = url)
                }
                if (isFinishing || isDestroyed) return@launch
                val message = if (added) R.string.bookmark_saved else R.string.bookmark_exists
                Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
                if (added) {
                    updateBookmarkButtonState(url)
                    launch(Dispatchers.IO) {
                        BookmarkSyncManager.pushBookmark(applicationContext, BookmarkEntity(title = title, url = url))
                    }
                    EngagementHelper.recordBookmarkAdded(this@MainActivity)
                    handleCoreOperationCompleted()
                    FirebaseInitializer.logEvent("bookmark_added", mapOf("host" to UrlUtils.hostOf(url)))
                    if (!isFullscreenMode && customView == null && summaryOverlayContainer.visibility != View.VISIBLE) {
                        SmartPromptHelper.maybeShowRatingAtValueMoment(this@MainActivity)
                    }
                }
            }
        }
        btnBookmark.setOnLongClickListener {
            saveCurrentPageForOfflineReading()
            true
        }

        urlInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                loadTypedUrl(urlInput.text.toString().trim())
                true
            } else {
                false
            }
        }

        urlInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateSuggestions(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
    }

    private fun saveCurrentPageForOfflineReading() {
        val url = (webView.url ?: urlInput.text.toString()).trim()
        if (!UrlUtils.isBrowsableUrl(url) || isDashboardOrAssetUrl(url)) return
        val fallbackTitle = webView.title.orEmpty().ifBlank { url }

        webView.evaluateJavascript(
            "(function() { return JSON.stringify({title: document.title || '', text: document.body ? document.body.innerText : ''}); })();"
        ) { jsonResult ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            lifecycleScope.launch {
                val (title, contentHtml, excerpt) = withContext(Dispatchers.Default) {
                    var parsedTitle = fallbackTitle
                    var fullText = ""
                    try {
                        if (!jsonResult.isNullOrBlank() && jsonResult != "null") {
                            val obj = when (val decoded = JSONTokener(jsonResult).nextValue()) {
                                is String -> JSONObject(decoded)
                                is JSONObject -> decoded
                                else -> null
                            }
                            if (obj != null) {
                                val pageTitle = obj.optString("title")
                                if (pageTitle.isNotBlank()) parsedTitle = pageTitle
                                fullText = obj.optString("text")
                                    .replace("\\n{3,}".toRegex(), "\n\n")
                                    .trim()
                                    .take(MAX_OFFLINE_TEXT_CHARS)
                            }
                        }
                    } catch (_: Exception) {
                        fullText = ""
                    }
                    val parsedExcerpt = fullText.take(250).replace("\\s+".toRegex(), " ").trim().ifBlank { parsedTitle }
                    val encodedHtml = if (fullText.isBlank()) "" else TextUtils.htmlEncode(fullText).replace("\n", "<br>")
                    Triple(parsedTitle, encodedHtml, parsedExcerpt)
                }

                val savedId = withContext(Dispatchers.IO) {
                    readLaterRepo.saveArticle(title, url, contentHtml, excerpt)
                }
                if (savedId > 0 && !isFinishing && !isDestroyed) {
                    FirebaseInitializer.logEvent("read_later_saved", mapOf("host" to UrlUtils.hostOf(url)))
                    Toast.makeText(applicationContext, R.string.read_later_saved, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private enum class SuggestionType {
        BOOKMARK,
        HISTORY,
        FREQUENT
    }

    private data class SearchSuggestion(
        val title: String,
        val url: String,
        val type: SuggestionType
    )

    private var autocompleteJob: Job? = null

    private fun updateSuggestions(input: String) {
        val query = input.trim()
        autocompleteJob?.cancel()

        // Only suggest while actively typing 2+ characters so 1-keystroke edits and programmatic
        // URL updates never trigger jarring suggestion pop-ins.
        if (!urlInput.hasFocus() || query.length < 2 || query.startsWith("file://")) {
            if (isShowingSuggestions) {
                populateBookmarkBar(realBookmarks)
            }
            return
        }

        autocompleteJob = lifecycleScope.launch {
            delay(260) // Calm debounce while typing on a TV remote

            val suggestions = withContext(Dispatchers.IO) {
                val results = mutableListOf<SearchSuggestion>()
                val seenUrls = mutableSetOf<String>()

                fun normalize(url: String): String =
                    url.lowercase()
                        .removePrefix("https://")
                        .removePrefix("http://")
                        .removePrefix("www.")
                        .removeSuffix("/")

                // 1. Frequently visited sites from History database
                val frequentHistory = historyRepo.searchFrequentSites(query, 3)
                frequentHistory.forEach { h ->
                    val norm = normalize(h.url)
                    if (seenUrls.add(norm)) {
                        results.add(SearchSuggestion(h.title.ifBlank { h.url }, h.url, SuggestionType.FREQUENT))
                    }
                }

                // 2. Bookmarks from database
                val matchingBookmarks = bookmarkRepo.searchBookmarks(query, 3)
                matchingBookmarks.forEach { b ->
                    val norm = normalize(b.url)
                    if (seenUrls.add(norm)) {
                        results.add(SearchSuggestion(b.title.ifBlank { b.url }, b.url, SuggestionType.BOOKMARK))
                    }
                }

                // 3. Search history from database
                val matchingHistory = historyRepo.searchHistory(query, 4)
                matchingHistory.forEach { h ->
                    val norm = normalize(h.url)
                    if (seenUrls.add(norm)) {
                        results.add(SearchSuggestion(h.title.ifBlank { h.url }, h.url, SuggestionType.HISTORY))
                    }
                }

                results.take(6)
            }

            if (urlInput.hasFocus() && suggestions.isNotEmpty()) {
                populateSuggestionChips(suggestions)
            } else if (isShowingSuggestions) {
                populateBookmarkBar(realBookmarks)
            }
        }
    }

    private fun populateSuggestionChips(suggestions: List<SearchSuggestion>) {
        isShowingSuggestions = suggestions.isNotEmpty()
        renderedBookmarkSnapshot = null
        bookmarkBarContainer.removeAllViews()
        if (suggestions.isEmpty()) {
            bookmarkBar.visibility = View.GONE
            return
        }

        val inflater = LayoutInflater.from(this)
        suggestions.forEach { item ->
            val chip = inflater.inflate(R.layout.item_bookmark_chip, bookmarkBarContainer, false)
            val tvChipTitle = chip.findViewById<TextView>(R.id.tvChipTitle)
            val ivChipIcon = chip.findViewById<ImageView>(R.id.ivChipIcon)
            chip.setBackgroundResource(ThemeHelper.getFocusableItemBackground(this))
            tvChipTitle.setTextColor(ThemeHelper.getTextPrimaryColor(this))
            tvChipTitle.text = item.title

            when (item.type) {
                SuggestionType.BOOKMARK -> {
                    ivChipIcon?.setImageResource(R.drawable.ic_nav_bookmark)
                    ivChipIcon?.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent))
                }
                SuggestionType.HISTORY, SuggestionType.FREQUENT -> {
                    ivChipIcon?.setImageResource(R.drawable.ic_nav_history)
                    ivChipIcon?.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent))
                }
            }

            FocusAnimationHelper.apply(chip)
            chip.setOnClickListener {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
                urlInput.clearFocus()
                urlInput.setText(item.url)
                loadTypedUrl(item.url)
            }
            bookmarkBarContainer.addView(chip)
        }

        showBookmarkBar()
    }

    private fun isCurrentPageDesktopMode(): Boolean {
        return ::webView.isInitialized && webView.settings.userAgentString?.contains("Windows NT") == true
    }

    private fun isCurrentPageBookmarked(urlOverride: String? = null): Boolean {
        val activeUrl = (urlOverride ?: if (::webView.isInitialized) webView.url else null)?.trim().orEmpty()
        if (activeUrl.isEmpty() || isDashboardOrAssetUrl(activeUrl)) return false
        return realBookmarks.any { it.url == activeUrl }
    }

    private fun updateBookmarkButtonState(urlOverride: String? = null) {
        if (!::btnBookmark.isInitialized) return
        val tint = if (isCurrentPageBookmarked(urlOverride)) {
            ThemeHelper.getAccentColor(this)
        } else {
            ThemeHelper.getTextPrimaryColor(this)
        }
        btnBookmark.imageTintList = ColorStateList.valueOf(tint)
    }

    private fun applySiteDesktopSetting(wantDesktop: Boolean) {
        val settings = webView.settings
        val currentlyDesktop = settings.userAgentString?.contains("Windows NT") == true
        btnDesktopMode.imageTintList = ColorStateList.valueOf(
            if (wantDesktop) ThemeHelper.getAccentColor(this) else ThemeHelper.getTextPrimaryColor(this)
        )
        if (currentlyDesktop == wantDesktop) return
        if (wantDesktop) {
            settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        } else {
            settings.userAgentString = null
            settings.useWideViewPort = false
            settings.loadWithOverviewMode = false
        }
    }

    private fun toggleDesktopMode() {
        val settings = webView.settings
        val isDesktop = settings.userAgentString?.contains("Windows NT") == true
        val nextDesktop = !isDesktop
        applySiteDesktopSetting(nextDesktop)

        val host = UrlUtils.hostOf(webView.url.orEmpty())
        if (host.isNotBlank()) {
            AppPreferences.setSiteDesktopMode(this, host, nextDesktop)
        }

        val msgRes = if (nextDesktop) R.string.nav_desktop_site_requested else R.string.nav_mobile_site_requested
        Toast.makeText(this, getString(msgRes), Toast.LENGTH_SHORT).show()
        webView.reload()
    }

    private fun cycleSiteTextZoom() {
        val currentUrl = webView.url.orEmpty()
        if (isDashboardOrAssetUrl(currentUrl)) return
        val host = UrlUtils.hostOf(currentUrl)
        val currentZoom = webView.settings.textZoom
        val nextZoom = when {
            currentZoom < 120 -> 125
            currentZoom < 145 -> 150
            currentZoom < 170 -> 175
            else -> 100
        }
        webView.settings.textZoom = nextZoom
        if (host.isNotBlank()) {
            AppPreferences.setSiteTextZoom(this, host, nextZoom)
        }
        Toast.makeText(this, getString(R.string.site_zoom_changed, nextZoom), Toast.LENGTH_SHORT).show()
    }

    private fun updateMouseModeButtonUi(enabled: Boolean) {
        if (!::btnMouseMode.isInitialized) return
        val tintColor = if (enabled) {
            ThemeHelper.getAccentColor(this)
        } else {
            ThemeHelper.getTextPrimaryColor(this)
        }
        btnMouseMode.imageTintList = ColorStateList.valueOf(tintColor)
        btnMouseMode.contentDescription = getString(
            if (enabled) R.string.mouse_mode_on else R.string.mouse_mode_off
        )
    }

    private fun setMouseMode(enabled: Boolean) {
        if (isSwitchingMode) return
        updateMouseModeButtonUi(enabled)
        if (virtualCursor.isEnabled == enabled) return
        isSwitchingMode = true
        try {
            virtualCursor.setEnabled(enabled)
            updateInputHint()

            if (enabled && !webView.hasFocus()) {
                webView.requestFocus()
            } else if (!enabled && webView.hasFocus()) {
                urlInput.requestFocus()
            }

            FirebaseInitializer.logEvent(
                if (enabled) "mouse_mode_on" else "mouse_mode_off",
                null
            )
        } finally {
            isSwitchingMode = false
        }
    }

    private val hideInputHintRunnable = Runnable {
        if (!isFinishing && !isDestroyed && ::tvInputHint.isInitialized) {
            FocusAnimationHelper.animateFloatingOut(tvInputHint, slideToTop = false)
        }
    }

    private fun showInputHint(message: String, durationMs: Long = 2200L) {
        tvInputHint.removeCallbacks(hideInputHintRunnable)
        tvInputHint.text = message
        if (tvInputHint.visibility != View.VISIBLE) {
            FocusAnimationHelper.animateFloatingIn(tvInputHint, slideFromTop = false)
        } else {
            tvInputHint.animate().cancel()
            tvInputHint.alpha = 1f
            tvInputHint.translationY = 0f
        }
        tvInputHint.postDelayed(hideInputHintRunnable, durationMs)
    }

    private fun updateInputHint() {
        val message = when {
            virtualCursor.isEnabled -> getString(R.string.input_hint_virtual_mouse)
            hasConnectedMouse() -> getString(R.string.input_hint_mouse)
            else -> getString(R.string.input_hint_default)
        }
        showInputHint(message, 2200L)
    }

    private var lastMouseCheckTime = 0L
    private var cachedMouseConnected = false

    private fun hasConnectedMouse(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - lastMouseCheckTime < 4000L) {
            return cachedMouseConnected
        }
        lastMouseCheckTime = now
        cachedMouseConnected = try {
            InputDevice.getDeviceIds().any { id ->
                val device = InputDevice.getDevice(id) ?: return@any false
                device.sources and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE
            }
        } catch (_: Exception) {
            false
        }
        return cachedMouseConnected
    }

    private fun setupToolbarButtons() {
        btnShowBookmarks.setOnClickListener {
            startActivity(Intent(this, BookmarksActivity::class.java))
        }
        btnShowHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun setupFocusAnimations() {
        FocusAnimationHelper.applyAll(
            btnBack, btnForward, btnRefresh, btnHome, btnBookmark, btnReadLater,
            btnShowBookmarks, btnShowHistory, btnSettings,
            btnFullscreen, btnDesktopMode, btnVoiceSearch, btnSummarize,
            btnGameMode, btnMouseMode,
            btnClaimGraceCredits, btnToggleEcoLite,
            btnSpeakSummary, btnShareSummaryQr, btnCopySummary, btnCloseSummary, btnCloseSummaryIcon
        )
        FocusAnimationHelper.apply(urlInput) { _, hasFocus ->
            if (!hasFocus) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
            }
        }
    }

    private val hideGameModeHudRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            FocusAnimationHelper.animateFloatingOut(gameModeOverlay, slideToTop = true)
        }
    }

    private fun toggleGameMode(enabled: Boolean? = null) {
        val target = enabled ?: !isGameModeActive
        if (isGameModeActive == target) return
        isGameModeActive = target

        handler.removeCallbacks(hideGameModeHudRunnable)

        if (target) {
            mouseModeBeforeGameMode = virtualCursor.isEnabled
            virtualCursor.setEnabled(false)
            updateMouseModeButtonUi(false)
            btnGameMode.imageTintList = ColorStateList.valueOf(ThemeHelper.getAccentColor(this))
            tvGameModeStatus.text = getString(R.string.game_mode_active_hint)
            FocusAnimationHelper.animateFloatingIn(gameModeOverlay, slideFromTop = true)
            handler.postDelayed(hideGameModeHudRunnable, 4000L)
            webView.requestFocus()
            Toast.makeText(this, R.string.game_mode_enabled, Toast.LENGTH_SHORT).show()
            FirebaseInitializer.logEvent("game_mode_enabled", null)
        } else {
            activeJoystickGameKey = null
            btnGameMode.imageTintList = ColorStateList.valueOf(ThemeHelper.getTextPrimaryColor(this))
            FocusAnimationHelper.animateFloatingOut(gameModeOverlay, slideToTop = true)
            virtualCursor.setEnabled(mouseModeBeforeGameMode)
            updateMouseModeButtonUi(mouseModeBeforeGameMode)
            Toast.makeText(this, R.string.game_mode_disabled, Toast.LENGTH_SHORT).show()
            FirebaseInitializer.logEvent("game_mode_disabled", null)
        }
    }

    private fun setGameModeButtonVisible(visible: Boolean) {
        val hadFocus = !visible && btnGameMode.hasFocus()
        btnGameMode.visibility = if (visible) View.VISIBLE else View.GONE
        btnSummarize.nextFocusRightId = if (visible) R.id.btnGameMode else R.id.btnMouseMode
        btnMouseMode.nextFocusLeftId = if (visible) R.id.btnGameMode else R.id.btnSummarize
        if (hadFocus) {
            btnMouseMode.requestFocus()
        }
    }

    private fun injectGameModeBridge(view: WebView?) {
        val js = """
            (function() {
                if (window.__tvnavGameBridgeReady) return;
                window.__tvnavGameBridgeReady = true;
                window.__tvnavLastNativeKey = {};
                ['keydown', 'keyup'].forEach(function(evtType) {
                    window.addEventListener(evtType, function(e) {
                        if (e.isTrusted && !e.__tvnavSynthetic) {
                            window.__tvnavLastNativeKey[evtType + '_' + e.keyCode] = Date.now();
                        }
                    }, true);
                });
                window.__tvnavSendGameKey = function(code, key, keyCode, isDown) {
                    var eventType = isDown ? 'keydown' : 'keyup';
                    var now = Date.now();
                    var lastNative = window.__tvnavLastNativeKey[eventType + '_' + keyCode] || 0;
                    if (now - lastNative < 35) return;
                    var ev = new KeyboardEvent(eventType, {
                        key: key,
                        code: code,
                        keyCode: keyCode,
                        which: keyCode,
                        bubbles: true,
                        cancelable: true
                    });
                    ev.__tvnavSynthetic = true;
                    var active = document.activeElement;
                    var target = (active && active !== document.documentElement) ? active : (document.body || window);
                    target.dispatchEvent(ev);
                };
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    private fun updateGameModeAvailability(url: String? = webView.url) {
        if (isGameModeActive) {
            setGameModeButtonVisible(true)
            return
        }

        // 1. Show if a physical gamepad / joystick device is connected
        val hasGamepad = try {
            InputDevice.getDeviceIds().any { id ->
                val device = InputDevice.getDevice(id) ?: return@any false
                (device.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD) ||
                (device.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
            }
        } catch (_: Exception) {
            false
        }

        if (hasGamepad) {
            setGameModeButtonVisible(true)
            return
        }

        // 2. Show if URL is on known web game portals
        val pageUrl = url?.lowercase().orEmpty()
        if (pageUrl.endsWith("offline_game.html")) {
            setGameModeButtonVisible(true)
            if (!isGameModeActive) {
                toggleGameMode(true)
            }
            return
        }
        val isGameSite = pageUrl.contains("poki.com") ||
                pageUrl.contains("crazygames.com") ||
                pageUrl.contains("itch.io") ||
                pageUrl.contains("y8.com") ||
                pageUrl.contains("krunker.io") ||
                pageUrl.contains("/game") ||
                pageUrl.contains("arcade")

        if (isGameSite) {
            setGameModeButtonVisible(true)
            return
        }

        // 3. Inspect DOM for interactive game canvas or embed containers
        webView.evaluateJavascript(
            "(function() { return !!(document.querySelector('canvas') || document.querySelector('embed') || document.querySelector('iframe[src*=\"game\"]')); })();"
        ) { result ->
            val hasCanvas = result?.equals("true", ignoreCase = true) == true
            runOnUiThread {
                if (!isFinishing && !isDestroyed && !isGameModeActive) {
                    setGameModeButtonVisible(hasCanvas)
                }
            }
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isGameModeActive) {
                    toggleGameMode(false)
                    return
                }
                if (summaryOverlayContainer.visibility == View.VISIBLE) {
                    closeSummaryOverlay()
                    return
                }
                if (voiceOverlay.visibility == View.VISIBLE) {
                    isVoiceListening = false
                    speechRecognizer?.cancel()
                    FocusAnimationHelper.animateFloatingOut(voiceOverlay, slideToTop = true)
                    webView.requestFocus()
                    return
                }
                if (customView != null) {
                    mainWebChromeClient?.onHideCustomView()
                    return
                }
                if (isFullscreenMode) {
                    toggleFullscreen(false)
                    resetInactivityTimer()
                    btnFullscreen.requestFocus()
                    return
                }
                if (urlInput.hasFocus()) {
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
                    urlInput.clearFocus()
                    webView.requestFocus()
                    return
                }
                if (isWebViewInputFocused || isKeyboardVisible()) {
                    webView.evaluateJavascript("if (document.activeElement && document.activeElement.blur) document.activeElement.blur();", null)
                    isWebViewInputFocused = false
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.hideSoftInputFromWindow(webView.windowToken, 0)
                    webView.requestFocus()
                    return
                }
                if (webView.canGoBack()) {
                    webView.goBack()
                    return
                }
                val homepage = resolveHomepage()
                val currentUrl = webView.url.orEmpty()
                if (currentUrl.isNotBlank() && currentUrl != homepage && !currentUrl.endsWith("dashboard.html")) {
                    webView.loadUrl(homepage)
                    Toast.makeText(this@MainActivity, getString(R.string.nav_returning_home), Toast.LENGTH_SHORT).show()
                    return
                }
                finishSafely()
            }
        })
    }

    private fun isDashboardOrAssetUrl(url: String): Boolean {
        return url.isBlank() || url.startsWith(TRUSTED_ASSET_PREFIX) || url.contains("dashboard.html")
    }

    private fun syncUrlBar(urlStr: String) {
        if (urlInput.hasFocus() || !UrlUtils.isBrowsableUrl(urlStr)) return
        val displayUrl = if (isDashboardOrAssetUrl(urlStr)) "" else urlStr
        if (urlInput.text?.toString() != displayUrl) {
            urlInput.setText(displayUrl)
        }
    }

    private fun loadInitialUrl(intent: Intent) {
        if (handleUrlIntent(intent)) return
        val homepage = resolveHomepage()
        webView.loadUrl(homepage)
        if (isDashboardOrAssetUrl(homepage)) {
            urlInput.setText("")
        } else {
            urlInput.setText(homepage)
        }
    }

    private fun handleUrlIntent(intent: Intent): Boolean {
        val url = intent.getStringExtra(EXTRA_URL)?.trim().orEmpty()
        if (!UrlUtils.isBrowsableUrl(url)) return false
        webView.loadUrl(url)
        if (isDashboardOrAssetUrl(url)) {
            urlInput.setText("")
        } else {
            urlInput.setText(url)
        }
        return true
    }

    private fun resolveHomepage(): String = AppPreferences.resolveHomepage(this)

    private fun loadTypedUrl(input: String) {
        if (input.isBlank()) return
        val url = if (input.startsWith(TRUSTED_ASSET_PREFIX)) input else UrlUtils.resolveInput(input)
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
        urlInput.clearFocus()
        webView.loadUrl(url)
        webView.requestFocus()
        FirebaseInitializer.logEvent("search", mapOf("query_length" to input.length))
    }

    private fun injectFocusStyle(view: WebView?) {
        val currentUrl = view?.url ?: ""
        if (currentUrl.startsWith("file:///android_asset/")) {
            // The local dashboard already has its own bespoke TV focus states; clean up injected style if present
            view?.evaluateJavascript("var s = document.getElementById('tvnav-focus-style'); if (s) s.remove();", null)
            return
        }
        val css = """
            *:focus:not(#search-input):not(.search-input),
            a:focus, button:focus,
            input:focus:not(#search-input):not(.search-input),
            select:focus, textarea:focus,
            [tabindex]:focus:not(#search-input):not(.search-input),
            [role="button"]:focus {
                outline: 3px solid #FFC857 !important;
                outline-offset: 3px !important;
                box-shadow: 0 0 16px rgba(255, 200, 87, 0.9), 0 0 28px rgba(255, 200, 87, 0.4) !important;
                transform: scale(1.04) !important;
                transition: transform 0.16s cubic-bezier(0.175, 0.885, 0.32, 1.275), box-shadow 0.16s ease !important;
                z-index: 99999 !important;
            }
        """.trimIndent().replace("\n", " ")
        val js = "(function() {" +
            "var parent = document.head || document.documentElement;" +
            "if (!parent) return;" +
            "var style = document.getElementById('tvnav-focus-style');" +
            "if (!style) {" +
            "style = document.createElement('style');" +
            "style.id = 'tvnav-focus-style';" +
            "parent.appendChild(style);" +
            "}" +
            "style.innerHTML = '$css';" +
            "})();"
        view?.evaluateJavascript(js, null)
    }

    private fun injectDarkMode(view: WebView?) {
        view?.evaluateJavascript(darkModeScript(true), null)
    }

    /**
     * Single source of truth for the fallback injected dark stylesheet (used only on older WebViews
     * lacking native ALGORITHMIC_DARKENING). Intentionally avoids CSS `filter:` on `video`/`img`
     * (which breaks hardware video overlay scanout and can stall Mali GLES drivers) and avoids
     * universal `*` selectors.
     */
    private fun darkModeScript(enabled: Boolean): String = if (enabled) {
        """
        (function() {
            var legacy = document.getElementById('tvnav-dark-mode');
            if (legacy) legacy.remove();
            var style = document.getElementById('__tvnav_dark_style__');
            if (!style) {
                style = document.createElement('style');
                style.id = '__tvnav_dark_style__';
                style.innerHTML = 'html, body { background-color: #121212 !important; color: #e6e6e6 !important; } p, span, h1, h2, h3, h4, h5, h6, li, td, th { color: #e6e6e6 !important; } a { color: #82b1ff !important; } input, textarea, select { background: #242424 !important; color: #ffffff !important; border-color: #3a3a3a !important; }';
                (document.head || document.documentElement).appendChild(style);
            }
        })();
        """.trimIndent()
    } else {
        """
        (function() {
            ['__tvnav_dark_style__', 'tvnav-dark-mode'].forEach(function(id) {
                var style = document.getElementById(id);
                if (style) style.remove();
            });
        })();
        """.trimIndent()
    }

    private fun updateNavButtonsState() {
        val canGoBack = webView.canGoBack()
        val canGoForward = webView.canGoForward()
        if (lastNavBackState == canGoBack && lastNavForwardState == canGoForward) return
        lastNavBackState = canGoBack
        lastNavForwardState = canGoForward

        val backHadFocus = btnBack.hasFocus()
        val forwardHadFocus = btnForward.hasFocus()

        btnBack.isEnabled = canGoBack
        btnBack.alpha = if (canGoBack) 1.0f else 0.4f

        btnForward.isEnabled = canGoForward
        btnForward.visibility = if (canGoForward) View.VISIBLE else View.GONE
        btnForward.alpha = 1.0f

        // Skip hidden Forward and disabled Back buttons cleanly during TV remote D-pad navigation
        btnBack.nextFocusRightId = if (canGoForward) R.id.btnForward else R.id.btnRefresh
        btnForward.nextFocusLeftId = if (canGoBack) R.id.btnBack else View.NO_ID
        btnRefresh.nextFocusLeftId = when {
            canGoForward -> R.id.btnForward
            canGoBack -> R.id.btnBack
            else -> View.NO_ID
        }

        if (forwardHadFocus && !canGoForward) {
            if (canGoBack) btnBack.requestFocus() else btnRefresh.requestFocus()
        } else if (backHadFocus && !canGoBack) {
            if (canGoForward) btnForward.requestFocus() else btnRefresh.requestFocus()
        }
    }

    private fun setupBookmarkBarFlow() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                bookmarkRepo.getAllBookmarks().collectLatest { list ->
                    realBookmarks = list
                    updateBookmarkButtonState()
                    if (urlInput.text.isNullOrBlank() || !urlInput.hasFocus()) {
                        populateBookmarkBar(list)
                    }
                }
            }
        }
    }

    private fun setupQuotaLedgerFlow() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.tdpham.navitvbrowser.util.UsageQuotaManager.observeQuotaSnapshot(this@MainActivity)
                    .collectLatest { snap ->
                        btnSummarize.contentDescription = getString(
                            R.string.nav_summarize_quota_desc,
                            getString(R.string.nav_summarize),
                            snap.remainingCredits,
                            snap.totalAllowance
                        )
                        refreshAiQuotaOverlayUi(lastSummaryTier, snap)
                    }
            }
        }
    }

    private fun populateBookmarkBar(list: List<BookmarkEntity>) {
        val visibleList = list.take(8)
        if (!isShowingSuggestions && renderedBookmarkSnapshot == visibleList && bookmarkBarContainer.childCount == visibleList.size) {
            if (visibleList.isEmpty()) {
                bookmarkBar.visibility = View.GONE
            } else if (isViewInUrlOrBookmarkBar(currentFocus)) {
                showBookmarkBar()
            }
            return
        }

        isShowingSuggestions = false
        renderedBookmarkSnapshot = visibleList
        bookmarkBarContainer.removeAllViews()
        if (visibleList.isEmpty()) {
            bookmarkBar.visibility = View.GONE
            return
        }

        val inflater = LayoutInflater.from(this)
        val chipBg = ThemeHelper.getFocusableItemBackground(this)
        val chipTextColor = ThemeHelper.getTextPrimaryColor(this)
        visibleList.forEach { bookmark ->
            val chip = inflater.inflate(R.layout.item_bookmark_chip, bookmarkBarContainer, false)
            val tvChipTitle = chip.findViewById<TextView>(R.id.tvChipTitle)
            chip.setBackgroundResource(chipBg)
            tvChipTitle.setTextColor(chipTextColor)
            tvChipTitle.text = bookmark.title

            FocusAnimationHelper.apply(chip)
            chip.setOnClickListener {
                val targetUrl = bookmark.url
                webView.loadUrl(targetUrl)
                urlInput.setText(if (isDashboardOrAssetUrl(targetUrl)) "" else targetUrl)
                webView.requestFocus()
                scheduleHideBookmarkBar(150L)
            }
            bookmarkBarContainer.addView(chip)
        }

        if (isViewInUrlOrBookmarkBar(currentFocus)) {
            showBookmarkBar()
        }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hideBookmarkRunnable = Runnable { animateBookmarkBarVisibility(false) }

    private fun showBookmarkBar() {
        handler.removeCallbacks(hideBookmarkRunnable)
        animateBookmarkBarVisibility(true)
    }

    private fun scheduleHideBookmarkBar(delayMs: Long = 2500L) {
        handler.removeCallbacks(hideBookmarkRunnable)
        handler.postDelayed(hideBookmarkRunnable, delayMs)
    }

    private fun animateBookmarkBarVisibility(show: Boolean) {
        if (isFinishing || isDestroyed) return
        val containerChildCount = bookmarkBarContainer.childCount
        if (containerChildCount == 0) {
            bookmarkBar.animate().cancel()
            bookmarkBar.visibility = View.GONE
            return
        }

        val targetVisibility = if (show) View.VISIBLE else View.GONE
        if (bookmarkBar.visibility == targetVisibility && (!show || bookmarkBar.alpha >= 0.99f)) return

        bookmarkBar.animate().cancel()
        if (show) {
            bookmarkBar.alpha = 0f
            bookmarkBar.visibility = View.VISIBLE
            bookmarkBar.animate()
                .alpha(1f)
                .setDuration(140L)
                .start()
        } else {
            bookmarkBar.animate()
                .alpha(0f)
                .setDuration(120L)
                .withEndAction {
                    bookmarkBar.visibility = View.GONE
                    bookmarkBar.alpha = 1f
                }
                .start()
        }
    }

    private fun setupBookmarkBarAutoHide() {
        val listener = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            if (isFinishing || isDestroyed) return@OnGlobalFocusChangeListener
            if (newFocus != null && isViewInUrlOrBookmarkBar(newFocus)) {
                showBookmarkBar()
            } else {
                if (isShowingSuggestions) {
                    populateBookmarkBar(realBookmarks)
                }
                scheduleHideBookmarkBar(180L)
            }
        }
        globalFocusChangeListener = listener
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(listener)
    }

    private fun isViewInUrlOrBookmarkBar(view: View?): Boolean {
        if (view == null) return false
        if (view.id == R.id.urlInput) return true
        var current: View? = view
        while (current != null) {
            if (current.id == R.id.bookmarkBar) return true
            val parent = current.parent
            current = if (parent is View) parent else null
        }
        return false
    }

    private fun isViewInToolbarOrBookmarkBar(view: View?): Boolean {
        var current: View? = view
        while (current != null) {
            if (current.id == R.id.toolbarScroll ||
                current.id == R.id.toolbarContainer ||
                current.id == R.id.bookmarkBar
            ) {
                return true
            }
            val parent = current.parent
            current = if (parent is View) parent else null
        }
        return false
    }

    private fun applyDarkMode(enabled: Boolean, showToast: Boolean = true, persist: Boolean = true) {
        isDarkModeActive = enabled
        if (persist) {
            AppPreferences.setForceDarkModeEnabled(this, enabled)
        }
        runCatching {
            FirebaseCrashlytics.getInstance().setCustomKey("force_dark", enabled)
        }

        val supportsAlgorithmicDarkening = WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        // WebSettingsCompat Darkening: prefer native ALGORITHMIC_DARKENING on API 33+ WebViews, fallback to FORCE_DARK on older ones
        if (supportsAlgorithmicDarkening) {
            try {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, enabled)
            } catch (_: Exception) {}
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            try {
                @Suppress("DEPRECATION")
                WebSettingsCompat.setForceDark(
                    webView.settings,
                    if (enabled) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
                )
            } catch (_: Exception) {}
        }

        // Only inject fallback CSS on external pages when native algorithmic darkening isn't available
        val currentUrl = webView.url.orEmpty()
        if (currentUrl.isNotBlank()) {
            if (!isDashboardOrAssetUrl(currentUrl) && !supportsAlgorithmicDarkening) {
                webView.evaluateJavascript(darkModeScript(enabled), null)
            } else {
                webView.evaluateJavascript(darkModeScript(false), null)
            }
        }
        if (showToast) {
            showModeNotice(getString(if (enabled) R.string.dark_mode_active else R.string.dark_mode_inactive))
        }
    }

    private fun startVoiceControl() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                RECORD_AUDIO_PERMISSION_CODE
            )
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            // Fallback to standard recognizer intent
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_search_prompt))
            }
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, VOICE_SEARCH_REQUEST_CODE)
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.error_voice_search_unsupported), Toast.LENGTH_SHORT).show()
            }
            return
        }

        isVoiceListening = true
        tvVoiceStatus.text = getString(R.string.voice_search_prompt)
        FocusAnimationHelper.animateFloatingIn(voiceOverlay, slideFromTop = true)

        try {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (isFinishing || isDestroyed) return
                        tvVoiceStatus.text = getString(R.string.voice_status_listening)
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        if (isFinishing || isDestroyed) return
                        tvVoiceStatus.text = getString(R.string.voice_status_processing)
                    }
                    override fun onError(error: Int) {
                        val wasListening = isVoiceListening
                        isVoiceListening = false
                        if (isFinishing || isDestroyed) return
                        FocusAnimationHelper.animateFloatingOut(voiceOverlay, slideToTop = true)
                        if (!wasListening) return
                        val errorMsg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> getString(R.string.voice_error_no_match)
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> getString(R.string.voice_error_timeout)
                            else -> getString(R.string.voice_error_generic)
                        }
                        Toast.makeText(applicationContext, errorMsg, Toast.LENGTH_SHORT).show()
                    }
                    override fun onResults(results: Bundle?) {
                        val wasListening = isVoiceListening
                        isVoiceListening = false
                        if (isFinishing || isDestroyed) return
                        FocusAnimationHelper.animateFloatingOut(voiceOverlay, slideToTop = true)
                        if (!wasListening) return
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spokenText = matches?.firstOrNull()?.trim()
                        if (!spokenText.isNullOrBlank()) {
                            handleVoiceCommandOrSearch(spokenText)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            isVoiceListening = false
            FocusAnimationHelper.animateFloatingOut(voiceOverlay, slideToTop = true)
            Toast.makeText(
                this,
                getString(
                    R.string.voice_error_speech,
                    e.message?.takeIf { it.isNotBlank() } ?: getString(R.string.error_unknown)
                ),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun handleVoiceCommandOrSearch(command: String) {
        val lower = command.lowercase().trim()
        when {
            lower == "back" || lower == "go back" -> {
                Toast.makeText(this, getString(R.string.voice_command_executed, getString(R.string.nav_back)), Toast.LENGTH_SHORT).show()
                if (webView.canGoBack()) webView.goBack()
            }
            lower == "forward" || lower == "go forward" -> {
                Toast.makeText(this, getString(R.string.voice_command_executed, getString(R.string.nav_forward)), Toast.LENGTH_SHORT).show()
                if (webView.canGoForward()) webView.goForward()
            }
            lower == "refresh" || lower == "reload" -> {
                Toast.makeText(this, getString(R.string.voice_command_executed, getString(R.string.nav_refresh)), Toast.LENGTH_SHORT).show()
                webView.reload()
            }
            lower == "home" || lower == "go home" -> {
                Toast.makeText(this, getString(R.string.voice_command_executed, getString(R.string.nav_home)), Toast.LENGTH_SHORT).show()
                val home = resolveHomepage()
                webView.loadUrl(home)
                if (isDashboardOrAssetUrl(home)) {
                    urlInput.setText("")
                } else {
                    urlInput.setText(home)
                }
            }
            lower == "dark mode" || lower == "night mode" || lower == "toggle dark mode" -> {
                applyDarkMode(!isDarkModeActive)
                Toast.makeText(this, getString(R.string.voice_command_executed, getString(R.string.nav_dark_mode)), Toast.LENGTH_SHORT).show()
            }
            lower == "fullscreen" || lower == "toggle fullscreen" -> {
                toggleFullscreen(!isFullscreenMode)
                Toast.makeText(this, getString(R.string.voice_command_executed, getString(R.string.nav_fullscreen)), Toast.LENGTH_SHORT).show()
            }
            lower == "bookmarks" || lower == "open bookmarks" || lower == "show bookmarks" -> {
                startActivity(Intent(this, BookmarksActivity::class.java))
            }
            lower == "history" || lower == "open history" || lower == "show history" -> {
                startActivity(Intent(this, HistoryActivity::class.java))
            }
            lower == "settings" || lower == "open settings" -> {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            lower == "summarize" || lower == "summarize page" || lower == "ai summary" -> {
                onSummarizeClicked()
            }
            lower == "read aloud" || lower == "listen" || lower == "speak" -> {
                if (summaryOverlayContainer.visibility == View.VISIBLE && tvSummaryContent.text.isNotBlank()) {
                    ttsHelper?.toggleSpeak(tvSummaryContent.text.toString())
                } else {
                    webView.evaluateJavascript("(function(){ return document.body ? document.body.innerText.slice(0, 3500) : ''; })();") { raw ->
                        if (isFinishing || isDestroyed) return@evaluateJavascript
                        val clean = try {
                            if (raw.isNullOrBlank() || raw == "null") ""
                            else JSONObject("{\"t\":$raw}").getString("t")
                        } catch (_: Exception) {
                            raw?.trim('"').orEmpty()
                        }
                        if (clean.isNotBlank()) {
                            ttsHelper?.toggleSpeak(clean)
                        } else {
                            Toast.makeText(applicationContext, R.string.ai_error_empty, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            lower == "qr code" || lower == "send to phone" || lower == "open on phone" -> {
                com.tdpham.navitvbrowser.util.ShareHelper.showPageQrDialog(this, webView.url, webView.title)
            }
            lower.startsWith("ask ") && !isDashboardOrAssetUrl(webView.url.orEmpty()) -> {
                val question = command.drop(4).trim()
                if (question.isNotBlank()) {
                    askQuestionAboutCurrentPage(question)
                }
            }
            else -> {
                urlInput.setText(command)
                loadTypedUrl(command)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RECORD_AUDIO_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoiceControl()
            } else {
                Toast.makeText(this, R.string.voice_perm_required, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VOICE_SEARCH_REQUEST_CODE && resultCode == RESULT_OK && data != null) {
            val results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            if (!results.isNullOrEmpty()) {
                val query = results[0].trim()
                handleVoiceCommandOrSearch(query)
            }
        }
    }

    private fun isKeyboardVisible(): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val insets = ViewCompat.getRootWindowInsets(window.decorView)
            if (insets != null) {
                return insets.isVisible(WindowInsetsCompat.Type.ime())
            }
        }
        return urlInput.hasFocus() || isWebViewInputFocused
    }

    /**
     * Lightweight delegated listeners with ZERO subtree MutationObservers and ZERO getComputedStyle
     * calls so the out-of-process WebView renderer never stalls during hardware video playback or
     * rapid virtual-cursor hover updates on low-end 32-bit TVs.
     */
    private fun injectInputFocusListeners(view: WebView?) {
        val js = """
            (function() {
                if (!window.__tvnavFocusDelegated) {
                    window.__tvnavFocusDelegated = true;
                    function isEditableTarget(el) {
                        if (!el || el.nodeType !== 1) return false;
                        var tag = el.tagName;
                        return tag === 'INPUT' || tag === 'TEXTAREA' || !!el.isContentEditable;
                    }
                    document.addEventListener('focusin', function(e) {
                        if (isEditableTarget(e.target) && window.AndroidApp) {
                            window.AndroidApp.onInputFocused();
                        }
                    }, true);
                    document.addEventListener('focusout', function(e) {
                        if (isEditableTarget(e.target) && window.AndroidApp) {
                            window.AndroidApp.onInputBlurred();
                        }
                    }, true);
                }
                if (!window.__tvnavMagnetBound) {
                    window.__tvnavMagnetBound = true;
                    window.__tvnavLastHover = null;
                    function setMagnetState(clickable) {
                        if (window.__tvnavLastHover !== clickable) {
                            window.__tvnavLastHover = clickable;
                            if (window.AndroidApp && window.AndroidApp.onInteractiveHover) {
                                window.AndroidApp.onInteractiveHover(clickable);
                            }
                        }
                    }
                    document.addEventListener('mouseover', function(e) {
                        var t = e.target;
                        var clickable = false;
                        if (t && t.closest) {
                            clickable = !!t.closest('a, button, input, select, textarea, label, summary, video, [role="button"], [role="link"], [role="tab"], [tabindex]:not([tabindex="-1"]), [onclick]');
                        }
                        if (!clickable && t && t.nodeType === 1 && t.style) {
                            clickable = t.style.cursor === 'pointer';
                        }
                        setMagnetState(clickable);
                    }, { passive: true });
                    window.addEventListener('scroll', function() {
                        setMagnetState(false);
                    }, { passive: true });
                }
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    private fun toggleFullscreen(enabled: Boolean) {
        if (isFullscreenMode == enabled) return
        isFullscreenMode = enabled

        toolbarScroll.animate().cancel()
        if (enabled) {
            toolbarScroll.animate()
                .alpha(0f)
                .translationY(-toolbarScroll.height.toFloat().coerceAtLeast(36f))
                .setDuration(170L)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .withEndAction {
                    toolbarScroll.visibility = View.GONE
                    toolbarScroll.alpha = 1f
                    toolbarScroll.translationY = 0f
                }
                .start()
        } else {
            toolbarScroll.alpha = 0f
            toolbarScroll.translationY = -24f * resources.displayMetrics.density
            toolbarScroll.visibility = View.VISIBLE
            toolbarScroll.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190L)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
        }

        val iconRes = if (enabled) R.drawable.ic_nav_fullscreen_exit else R.drawable.ic_nav_fullscreen
        btnFullscreen.setImageResource(iconRes)
        btnFullscreen.animate()
            .scaleX(if (enabled) 1.08f else 1f)
            .scaleY(if (enabled) 1.08f else 1f)
            .setDuration(140)
            .start()

        if (!enabled) {
            resetInactivityTimer(force = true)
        }
        FirebaseInitializer.logEvent(
            if (enabled) "fullscreen_on" else "fullscreen_off",
            null
        )
    }

    private fun resetInactivityTimer(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastInactivityResetMs < 500L) return
        lastInactivityResetMs = now
        handler.removeCallbacks(autoFullscreenRunnable)
        if (AppPreferences.isAutoFullscreenEnabled(this)) {
            val isEditing = urlInput.hasFocus()
            val isSummaryOpen = ::summaryOverlayContainer.isInitialized && summaryOverlayContainer.visibility == View.VISIBLE
            val isVoiceOpen = ::voiceOverlay.isInitialized && voiceOverlay.visibility == View.VISIBLE
            if (!isFullscreenMode && !isEditing && !isSummaryOpen && !isVoiceOpen) {
                handler.postDelayed(autoFullscreenRunnable, autoFullscreenDelayMs)
            }
        }
    }

    inner class WebAppInterface {
        @android.webkit.JavascriptInterface
        fun onInputFocused() {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    isWebViewInputFocused = true
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun onInputBlurred() {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    isWebViewInputFocused = false
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun isLightTheme(): Boolean {
            return ThemeHelper.isLightTheme(this@MainActivity)
        }

        @android.webkit.JavascriptInterface
        fun getSuggestionsJson(): String {
            return com.tdpham.navitvbrowser.data.PortalSuggestionsManager.getSuggestionsJson(this@MainActivity)
        }

        /**
         * The bridge is registered for every page, so any website could call the navigation methods.
         * Only the bundled dashboard (loaded from app assets) is allowed to trigger them.
         */
        private fun runIfTrustedPage(action: () -> Unit) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed && webView.url.orEmpty().startsWith(TRUSTED_ASSET_PREFIX)) {
                    action()
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun openBookmarks() {
            runIfTrustedPage {
                startActivity(Intent(this@MainActivity, BookmarksActivity::class.java))
            }
        }

        @android.webkit.JavascriptInterface
        fun openReadLater() {
            runIfTrustedPage {
                startActivity(Intent(this@MainActivity, ReadLaterActivity::class.java))
            }
        }

        @android.webkit.JavascriptInterface
        fun openHistory() {
            runIfTrustedPage {
                startActivity(Intent(this@MainActivity, HistoryActivity::class.java))
            }
        }

        @android.webkit.JavascriptInterface
        fun openSettings() {
            runIfTrustedPage {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            }
        }

        @android.webkit.JavascriptInterface
        fun onInteractiveHover(hovering: Boolean) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed && ::virtualCursor.isInitialized) {
                    virtualCursor.setHoveringInteractive(hovering)
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun getDashboardLabelsJson(): String {
            return JSONObject().apply {
                put("quickSearch", getString(R.string.dashboard_quick_search_label))
                put("allPortals", getString(R.string.dashboard_all_portals))
            }.toString()
        }

        @android.webkit.JavascriptInterface
        fun openUrl(url: String) {
            runIfTrustedPage {
                loadTypedUrl(url)
            }
        }

        @android.webkit.JavascriptInterface
        fun focusUrlBar() {
            runIfTrustedPage {
                if (isFullscreenMode) {
                    toggleFullscreen(false)
                }
                urlInput.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.showSoftInput(urlInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun onSummarizeClicked() {
        val url = webView.url
        if (url == null || !UrlUtils.isBrowsableUrl(url) || url.startsWith("file:///")) {
            Toast.makeText(this, getString(R.string.ai_error_empty), Toast.LENGTH_SHORT).show()
            return
        }

        val js = """
            (function() {
                var text = "";
                var elements = document.querySelectorAll('p, h1, h2, h3, li, article');
                for (var i = 0; i < elements.length; i++) {
                    text += elements[i].innerText + " ";
                }
                text = text.trim();
                if (text.length < 120 && document.body && document.body.innerText) {
                    text = document.body.innerText.trim();
                }
                return text;
            })();
        """.trimIndent()

        aiRequestJob?.cancel()
        setSummarizeLoading(true)
        val progressToast = Toast.makeText(this, getString(R.string.ai_summarizing), Toast.LENGTH_LONG)
        progressToast.show()
        val requestUrl = url

        webView.evaluateJavascript(js) { extractedText ->
            if (isFinishing || isDestroyed || webView.url != requestUrl) {
                setSummarizeLoading(false)
                progressToast.cancel()
                return@evaluateJavascript
            }
            val cleanText = try {
                if (extractedText == null || extractedText == "null") null
                else JSONObject("{\"text\":$extractedText}").getString("text")
            } catch (e: Exception) {
                extractedText?.replace("^\"|\"$".toRegex(), "")
            }?.trim()

            if (cleanText.isNullOrBlank()) {
                setSummarizeLoading(false)
                progressToast.cancel()
                Toast.makeText(applicationContext, getString(R.string.ai_error_empty), Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }

            val compactText = AiHelper.compactPageTextForAi(cleanText)
            lastExtractedPageText = compactText

            aiRequestJob?.cancel()
            aiRequestJob = lifecycleScope.launch {
                try {
                    val result = AiHelper.getSummaryDetailed(this@MainActivity, compactText)
                    if (isFinishing || isDestroyed || webView.url != requestUrl) return@launch

                    result.onSuccess { response ->
                        EngagementHelper.recordAiSummary(this@MainActivity)
                        handleCoreOperationCompleted()
                        pendingValuePromptAfterSummary = true
                        FirebaseInitializer.logEvent(
                            "ai_summary_completed",
                            mapOf(
                                "tier" to response.usedTier.name,
                                "from_cache" to response.fromCache
                            )
                        )
                        lastSummaryTier = response.usedTier
                        showSummaryDialog(response.text, response.usedTier)
                    }.onFailure { error ->
                        val message = when (error.message) {
                            "API_KEY_MISSING" -> getString(R.string.ai_error_key_missing)
                            "EMPTY_TEXT" -> getString(R.string.ai_error_empty)
                            else -> getString(R.string.ai_error_generic)
                        }
                        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                    }
                } finally {
                    setSummarizeLoading(false)
                    progressToast.cancel()
                }
            }
        }
    }

    private fun askQuestionAboutCurrentPage(question: String) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(etAskPageQuestion.windowToken, 0)
        etAskPageQuestion.setText("")
        val requestUrl = webView.url.orEmpty()

        fun runQuestionWithPageText(pageText: String) {
            if (isFinishing || isDestroyed) return
            aiRequestJob?.cancel()
            setSummarizeLoading(true)
            val progressToast = Toast.makeText(this, getString(R.string.ai_asking_question), Toast.LENGTH_SHORT)
            progressToast.show()
            aiRequestJob = lifecycleScope.launch {
                try {
                    val result = AiHelper.askPageQuestionDetailed(this@MainActivity, question, pageText)
                    if (isFinishing || isDestroyed || webView.url.orEmpty() != requestUrl) return@launch
                    result.onSuccess { response ->
                        handleCoreOperationCompleted()
                        pendingValuePromptAfterSummary = true
                        FirebaseInitializer.logEvent(
                            "ai_question_completed",
                            mapOf(
                                "tier" to response.usedTier.name,
                                "from_cache" to response.fromCache
                            )
                        )
                        lastSummaryTier = response.usedTier
                        val formattedAnswer = getString(R.string.ai_question_answer_format, question, response.text)
                        showSummaryDialog(formattedAnswer, response.usedTier)
                    }.onFailure {
                        Toast.makeText(applicationContext, getString(R.string.ai_error_generic), Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    setSummarizeLoading(false)
                    progressToast.cancel()
                }
            }
        }

        if (lastExtractedPageText.isNotBlank()) {
            runQuestionWithPageText(lastExtractedPageText)
            return
        }

        val js = "(function() { return document.body ? document.body.innerText.slice(0, 4000) : ''; })();"
        webView.evaluateJavascript(js) { raw ->
            if (isFinishing || isDestroyed || webView.url.orEmpty() != requestUrl) return@evaluateJavascript
            val clean = try {
                if (raw.isNullOrBlank() || raw == "null") ""
                else JSONObject("{\"t\":$raw}").getString("t")
            } catch (_: Exception) {
                raw?.trim('"').orEmpty()
            }.trim()
            if (clean.isBlank()) {
                Toast.makeText(applicationContext, getString(R.string.ai_error_empty), Toast.LENGTH_SHORT).show()
            } else {
                lastExtractedPageText = clean
                runQuestionWithPageText(clean)
            }
        }
    }

    private fun refreshAiQuotaOverlayUi(
        usedTier: com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier,
        snap: com.tdpham.navitvbrowser.util.UsageQuotaManager.QuotaSnapshot =
            com.tdpham.navitvbrowser.util.UsageQuotaManager.getSnapshot(this)
    ) {
        val (hours, mins) = com.tdpham.navitvbrowser.util.UsageQuotaManager.getTimeUntilReset()

        btnToggleEcoLite.text = getString(
            if (snap.ecoLiteMode) R.string.ai_eco_lite_on else R.string.ai_eco_lite_off
        )
        btnClaimGraceCredits.visibility = if ((snap.isExhausted || usedTier == com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier.TIER_3_LOCAL_ZERO_COST) && !snap.graceClaimed) {
            View.VISIBLE
        } else {
            View.GONE
        }

        val statusBase = when (usedTier) {
            com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier.TIER_1_PRIMARY_CLOUD ->
                getString(R.string.ai_tier_1_status, snap.remainingCredits, snap.totalAllowance, hours, mins)
            com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier.TIER_2_ECONOMY_LITE ->
                getString(R.string.ai_tier_2_status, snap.remainingCredits, snap.totalAllowance, hours, mins)
            com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier.TIER_3_LOCAL_ZERO_COST ->
                getString(R.string.ai_tier_3_status, hours, mins)
        }

        tvAiQuotaStatus.text = if (snap.isAtOrAboveSoftNudge && !snap.ecoLiteMode) {
            "$statusBase\n${getString(R.string.ai_soft_nudge_hint).replace("%%", "%")}"
        } else {
            statusBase
        }
    }

    private fun showSummaryDialog(
        summary: String,
        usedTier: com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier = com.tdpham.navitvbrowser.util.AiModelConfig.CapabilityTier.TIER_1_PRIMARY_CLOUD
    ) {
        val wasVisible = summaryOverlayContainer.visibility == View.VISIBLE
        tvSummaryContent.text = summary
        if (wasVisible) {
            tvSummaryContent.alpha = 0f
            tvSummaryContent.animate().alpha(1f).setDuration(180L).start()
        } else {
            tvSummaryContent.alpha = 1f
        }
        refreshAiQuotaOverlayUi(usedTier)
        summaryOverlayContainer.visibility = View.VISIBLE
        if (!wasVisible) {
            summaryOverlayContainer.findViewById<View>(R.id.cardSummary)?.let { card ->
                FocusAnimationHelper.animateModalCardIn(card)
            }
        }
        btnSpeakSummary.requestFocus()
    }

    private fun handleCoreOperationCompleted() {
        // Silently track completed actions without interrupting browsing with modal milestone dialogs.
        com.tdpham.navitvbrowser.util.DonationManager.recordCoreOperation(this)
    }
}
