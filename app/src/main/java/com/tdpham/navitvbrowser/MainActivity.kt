package com.tdpham.navitvbrowser

import androidx.activity.result.contract.ActivityResultContracts
import com.tdpham.navitvbrowser.update.InAppUpdateController
import com.tdpham.navitvbrowser.update.InAppUpdateDialogObserver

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
import com.tdpham.navitvbrowser.ui.SleepTimerController
import com.tdpham.navitvbrowser.ui.SleepTimerMath
import com.tdpham.navitvbrowser.ui.ThemeHelper
import com.tdpham.navitvbrowser.data.entity.BookmarkEntity
import com.tdpham.navitvbrowser.data.entity.HistoryEntity
import kotlinx.coroutines.flow.collectLatest
import com.tdpham.navitvbrowser.data.db.BrowserDatabase
import com.tdpham.navitvbrowser.data.repository.BookmarkRepository
import com.tdpham.navitvbrowser.data.repository.HistoryRepository
import com.tdpham.navitvbrowser.data.repository.ReadLaterRepository
import com.tdpham.navitvbrowser.data.sync.BookmarkSyncManager
import android.webkit.CookieManager
import com.tdpham.navitvbrowser.browser.BrowserTabManager
import com.tdpham.navitvbrowser.browser.BrowserTabSummary
import com.tdpham.navitvbrowser.browser.DashboardPersonalizer
import com.tdpham.navitvbrowser.browser.PrivateBrowsingCleaner
import com.tdpham.navitvbrowser.browser.PrivateSessionPolicy
import com.tdpham.navitvbrowser.browser.TabSessionSerializer
import com.tdpham.navitvbrowser.browser.TabSessionStore
import com.tdpham.navitvbrowser.browser.ClosedTabStack
import com.tdpham.navitvbrowser.browser.WebMediaKeyController
import com.tdpham.navitvbrowser.companion.PhoneCompanionProtocol
import com.tdpham.navitvbrowser.companion.PhoneCompanionServer
import com.tdpham.navitvbrowser.ui.FindInPageController
import com.tdpham.navitvbrowser.ui.FocusAnimationHelper
import com.tdpham.navitvbrowser.ui.InputHelper
import com.tdpham.navitvbrowser.ui.PhoneCompanionDialogHelper
import com.tdpham.navitvbrowser.ui.QuickMenuController
import com.tdpham.navitvbrowser.ui.ReaderModeController
import com.tdpham.navitvbrowser.ui.TabSwitcherController
import com.tdpham.navitvbrowser.ui.VirtualCursorController
import com.tdpham.navitvbrowser.ui.applySmoothOpenTransition
import com.tdpham.navitvbrowser.ui.dismissSafely
import com.tdpham.navitvbrowser.ui.finishSafely
import com.tdpham.navitvbrowser.ui.recreateSafely
import com.tdpham.navitvbrowser.util.WebViewMemoryManager
import com.tdpham.navitvbrowser.util.AiHelper
import com.tdpham.navitvbrowser.util.AppPreferences
import com.tdpham.navitvbrowser.util.DownloadTracker
import com.tdpham.navitvbrowser.util.EmbeddedAdBlocker
import com.tdpham.navitvbrowser.util.EngagementHelper
import com.tdpham.navitvbrowser.util.FirebaseInitializer
import com.tdpham.navitvbrowser.util.RatingHelper
import com.tdpham.navitvbrowser.util.RemoteConfigHelper
import com.tdpham.navitvbrowser.util.SearchEngine
import com.tdpham.navitvbrowser.util.SmartPromptHelper
import com.tdpham.navitvbrowser.util.UpdateHelper
import com.tdpham.navitvbrowser.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class MainActivity : ComponentActivity() {
    private lateinit var inAppUpdateController: InAppUpdateController
    private var inAppUpdateDialogObserver: InAppUpdateDialogObserver? = null

    private val inAppUpdateLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        inAppUpdateController.handleActivityResult(result.resultCode)
    }


    companion object {
        const val EXTRA_URL = "extra_url"
        private const val KEY_SAVED_URL = "saved_url"
        private const val KEY_SAVED_TAB_URLS = "saved_tab_urls"
        private const val KEY_SAVED_ACTIVE_TAB_INDEX = "saved_active_tab_index"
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

    private lateinit var webViewHost: FrameLayout
    private lateinit var tabManager: BrowserTabManager
    private lateinit var tabSwitcherController: TabSwitcherController
    private lateinit var quickMenuController: QuickMenuController
    private lateinit var findInPageController: FindInPageController
    private lateinit var readerModeController: ReaderModeController
    private lateinit var sleepTimerController: SleepTimerController
    private lateinit var phoneCompanionDialogHelper: PhoneCompanionDialogHelper
    private var phoneCompanionServer: PhoneCompanionServer? = null
    private val pageHostByTab = ConcurrentHashMap<String, String>()
    private val closedTabStack = ClosedTabStack()

    @Volatile
    private var latestActivePageTitle: String = ""

    @Volatile
    private var latestActivePageUrl: String = ""

    @Volatile
    private var isTrustedDashboardActive: Boolean = true

    private val trustedDashboardByTab = ConcurrentHashMap<String, Boolean>()
    private val appliedProgressAdBlockTabs = ConcurrentHashMap.newKeySet<String>()
    private var normalSessionBackup: Pair<List<TabSessionSerializer.SavedTabEntry>, Int>? = null

    @Volatile
    private var cachedActiveDownloadsCount: Int = 0

    @Volatile
    private var isRefreshingDownloadsCount: Boolean = false

    private var hasStartedDeferredInit = false

    @Volatile
    private var cachedPersonalDashboardJson: String = "{}"

    private var recentHistoryItems: List<HistoryEntity> = emptyList()

    private val privateSessionPolicy = PrivateSessionPolicy()

    @Volatile
    private var isPrivateModeActive: Boolean = false

    private val webView: WebView
        get() = tabManager.activeWebView

    private fun hasActiveWebView(): Boolean = ::tabManager.isInitialized && tabManager.tabCount() > 0

    private lateinit var urlInput: EditText
    private lateinit var btnBack: ImageButton
    private lateinit var btnRefresh: ImageButton
    private lateinit var btnHome: ImageButton
    private lateinit var btnVoiceSearch: ImageButton
    private lateinit var btnGameMode: ImageButton
    private lateinit var btnTabs: Button
    private lateinit var btnQuickMenu: ImageButton
    private lateinit var ivCursor: ImageView
    private lateinit var cursorRipple: View
    private lateinit var gameModeOverlay: FrameLayout
    private lateinit var tvGameModeStatus: TextView
    private lateinit var webViewContainer: View
    private lateinit var progressBar: ProgressBar
    private lateinit var privateModeBanner: View
    private lateinit var btnExitPrivateMode: Button
    private lateinit var tvInputHint: TextView
    private lateinit var bookmarkBar: View
    private lateinit var bookmarkBarContainer: LinearLayout
    private lateinit var toolbarScroll: View
    private lateinit var toolbarContainer: View
    private lateinit var rootLayout: View
    private lateinit var customViewContainer: FrameLayout

    private var isGameModeActive = false
    private var mouseModeBeforeGameMode = true
    private var activeJoystickGameKey: Triple<String, String, Int>? = null
    private var isVoiceListening = false
    private var latestRemainingAiCredits: Int = com.tdpham.navitvbrowser.util.UsageQuotaManager.DAILY_BASE_ALLOWANCE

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

    private var realBookmarks: List<BookmarkEntity> = emptyList()
    private var renderedBookmarkSnapshot: List<BookmarkEntity>? = null
    private var isShowingSuggestions = false
    private var globalFocusChangeListener: android.view.ViewTreeObserver.OnGlobalFocusChangeListener? = null
    private val activePopupWebViews = mutableSetOf<WebView>()
    private var lastNavBackState: Boolean? = null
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
            !isAnyOverlayVisible() &&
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

        inAppUpdateController = InAppUpdateController(this).also {
            it.attach(inAppUpdateLauncher)
        }
        inAppUpdateDialogObserver = InAppUpdateDialogObserver(this, inAppUpdateController).also {
            it.observe()
        }
        inAppUpdateController.checkForUpdates(manual = false, autoLaunchFlow = true)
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
                Toast.makeText(this, getString(R.string.error_generic_app, msg.ifBlank { getString(R.string.error_unknown) }), Toast.LENGTH_LONG).show()
                finishSafely()
                return
            }
        }
        applySmoothOpenTransition()

        val db = BrowserDatabase.getInstance(applicationContext)
        historyRepo = HistoryRepository(db.historyDao())
        bookmarkRepo = BookmarkRepository(db.bookmarkDao())
        readLaterRepo = ReadLaterRepository(db.readLaterDao())

        webViewHost = findViewById(R.id.webViewHost)
        urlInput = findViewById(R.id.urlInput)
        btnBack = findViewById(R.id.btnBack)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnHome = findViewById(R.id.btnHome)
        btnVoiceSearch = findViewById(R.id.btnVoiceSearch)
        btnGameMode = findViewById(R.id.btnGameMode)
        btnTabs = findViewById(R.id.btnTabs)
        btnQuickMenu = findViewById(R.id.btnQuickMenu)
        ivCursor = findViewById(R.id.ivCursor)
        cursorRipple = findViewById(R.id.cursorRipple)
        gameModeOverlay = findViewById(R.id.gameModeOverlay)
        tvGameModeStatus = findViewById(R.id.tvGameModeStatus)
        webViewContainer = findViewById(R.id.webViewContainer)
        progressBar = findViewById(R.id.progressBar)
        privateModeBanner = findViewById(R.id.privateModeBanner)
        btnExitPrivateMode = findViewById(R.id.btnExitPrivateMode)
        FocusAnimationHelper.apply(btnExitPrivateMode)
        btnExitPrivateMode.setOnClickListener { exitPrivateMode(restoreNormalSession = true) }
        tvInputHint = findViewById(R.id.tvInputHint)
        bookmarkBar = findViewById(R.id.bookmarkBar)
        bookmarkBarContainer = findViewById(R.id.bookmarkBarContainer)
        toolbarScroll = findViewById(R.id.toolbarScroll)
        toolbarContainer = findViewById(R.id.toolbarContainer)
        rootLayout = findViewById(R.id.rootLayout)
        customViewContainer = findViewById(R.id.customViewContainer)
        updateUrlInputHint()

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            webViewHost.defaultFocusHighlightEnabled = false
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
        btnCloseSummary.setOnClickListener { dismissSummaryOverlay() }
        btnCloseSummaryIcon.setOnClickListener { dismissSummaryOverlay() }

        // Voice Overlay
        voiceOverlay = findViewById(R.id.voiceOverlay)
        tvVoiceStatus = findViewById(R.id.tvVoiceStatus)

        // Initial setup for custom ad rules and allowlist
        EmbeddedAdBlocker.updateCustomRules(AppPreferences.getCustomAdRules(this))
        EmbeddedAdBlocker.updateAllowedHosts(AppPreferences.getAdBlockAllowedHosts(this))

        // Initialize modular Tab Switcher & Slide-Out Quick Menu controllers
        tabSwitcherController = TabSwitcherController(
            context = this,
            overlay = findViewById(R.id.tabSwitcherOverlay),
            onSelectTab = { tabId ->
                tabManager.switchToTab(tabId)
                webView.requestFocus()
            },
            onCloseTab = { tabId ->
                closeTabWithHistory(tabId)
                tabSwitcherController.updateIfVisible(
                    tabManager.getTabSummaries(),
                    tabManager.maxTabs,
                    closedTabStack.size()
                )
            },
            onNewTab = {
                tabSwitcherController.hide(invokeDismissCallback = false)
                openNewBlankTab()
            },
            onReopenClosedTab = {
                tabSwitcherController.hide(invokeDismissCallback = false)
                reopenLastClosedTab()
            },
            onCloseOtherTabs = {
                val activeId = tabManager.activeTabId
                val closed = tabManager.getTabSummaries().filter { it.id != activeId }
                closed.forEach { summary ->
                    closedTabStack.push(summary.url, summary.title, isPrivate = isPrivateModeActive)
                    pageHostByTab.remove(summary.id)
                    trustedDashboardByTab.remove(summary.id)
                    appliedProgressAdBlockTabs.remove(summary.id)
                    EmbeddedAdBlocker.clearTab(summary.id)
                }
                val closedCount = tabManager.closeOtherTabs()
                if (closedCount > 0) {
                    Toast.makeText(this, getString(R.string.tabs_closed_others_toast, closedCount), Toast.LENGTH_SHORT).show()
                }
                tabSwitcherController.updateIfVisible(
                    tabManager.getTabSummaries(),
                    tabManager.maxTabs,
                    closedTabStack.size()
                )
            },
            onDismissed = {
                updateOverlayFocusContainment()
                if (hasActiveWebView()) webView.requestFocus()
            }
        ).also { it.onVisibilityChanged = { updateOverlayFocusContainment() } }

        phoneCompanionDialogHelper = PhoneCompanionDialogHelper(this)

        findInPageController = FindInPageController(
            context = this,
            container = findViewById(R.id.findInPageBar),
            webViewProvider = { if (hasActiveWebView()) webView else null },
            onDismissed = {
                if (hasActiveWebView()) webView.requestFocus()
            }
        )

        readerModeController = ReaderModeController(
            context = this,
            overlay = findViewById(R.id.readerModeOverlay),
            onSpeakToggle = { textToSpeak ->
                ttsHelper?.toggleSpeak(textToSpeak)
            },
            onSaveOffline = {
                saveCurrentPageForOfflineReading()
            },
            onDismissed = {
                updateOverlayFocusContainment()
                ttsHelper?.stop()
                if (hasActiveWebView()) webView.requestFocus()
            }
        ).also { it.onVisibilityChanged = { updateOverlayFocusContainment() } }

        sleepTimerController = SleepTimerController(
            context = this,
            banner = findViewById(R.id.sleepTimerBanner),
            onStateChanged = {
                refreshQuickMenuIfVisible()
            },
            onTimerExpired = {
                pauseAllWebMediaAndExitForSleepTimer()
            }
        )

        quickMenuController = QuickMenuController(
            context = this,
            overlay = findViewById(R.id.quickMenuOverlay),
            callbacks = object : QuickMenuController.Callbacks {
                override fun onNewTab() = openNewBlankTab()
                override fun onReopenClosedTab() = reopenLastClosedTab()
                override fun onTogglePrivateMode() = togglePrivateMode()
                override fun onToggleAdBlockForSite() = toggleAdBlockForCurrentSite()
                override fun onOpenReaderMode() = openReaderMode()
                override fun onFindInPage() {
                    if (hasActiveWebView()) {
                        findInPageController.show()
                    }
                }
                override fun onChooseSearchEngine() = showSearchEnginePickerDialog()
                override fun onForward() {
                    if (hasActiveWebView() && webView.canGoForward()) webView.goForward()
                }
                override fun onToggleBookmark() = bookmarkCurrentPage()
                override fun onSaveReadLater() = saveCurrentPageForOfflineReading()
                override fun onSummarizePage() = onSummarizeClicked()
                override fun onOpenPhoneCompanion() = openPhoneCompanionDialog()
                override fun onShareQr() {
                    if (hasActiveWebView()) {
                        com.tdpham.navitvbrowser.util.ShareHelper.showPageQrDialog(this@MainActivity, webView.url, webView.title)
                    }
                }
                override fun onToggleVirtualMouse() {
                    val nextState = !virtualCursor.isEnabled
                    setMouseMode(nextState)
                    showModeNotice(getString(if (nextState) R.string.mode_virtual_mouse else R.string.mode_dpad))
                }
                override fun onToggleDesktopMode() = toggleDesktopMode()
                override fun onCycleTextZoom() {
                    cycleSiteTextZoom()
                    refreshQuickMenuIfVisible()
                }
                override fun onResetSiteView() = resetCurrentSiteView()
                override fun onOpenSleepTimer() = showSleepTimerDialog()
                override fun onToggleFullscreen() = toggleFullscreen(!isFullscreenMode)
                override fun onToggleDarkMode() = applyDarkMode(!isDarkModeActive)
                override fun onToggleGameMode() = toggleGameMode()
                override fun onOpenBookmarks() = startActivity(Intent(this@MainActivity, BookmarksActivity::class.java))
                override fun onOpenReadLater() = startActivity(Intent(this@MainActivity, ReadLaterActivity::class.java))
                override fun onOpenDownloads() = startActivity(Intent(this@MainActivity, DownloadsActivity::class.java))
                override fun onOpenHistory() = startActivity(Intent(this@MainActivity, HistoryActivity::class.java))
                override fun onOpenSettings() = startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                override fun onDismissed() {
                    updateOverlayFocusContainment()
                    if (hasActiveWebView()) webView.requestFocus()
                }
            }
        ).also { it.onVisibilityChanged = { updateOverlayFocusContainment() } }

        // Initialize multi-tab session manager with memory-bounded warm WebView pool
        tabManager = BrowserTabManager(
            context = this,
            webViewHost = webViewHost,
            defaultHomepageProvider = { resolveHomepage() },
            defaultTabTitle = getString(R.string.tabs_default_title),
            configureWebView = { targetWebView, tabId ->
                configureWebViewInstance(targetWebView, tabId)
            },
            onActiveWebViewChanged = { activeWv, record ->
                handleActiveTabChanged(activeWv, record.url)
            },
            onTabsChanged = { summaries, _ ->
                updateTabBadgeUi(summaries)
                persistTabSession()
            }
        )

        // Init Dark Mode preference before creating the initial tab
        isDarkModeActive = AppPreferences.isForceDarkModeEnabled(this)

        val recovering = recoverToHomepage
        recoverToHomepage = false
        val savedTabUrls = savedInstanceState?.getStringArrayList(KEY_SAVED_TAB_URLS)
        val savedActiveIdx = savedInstanceState?.getInt(KEY_SAVED_ACTIVE_TAB_INDEX, 0) ?: 0
        val restoreUrl = savedInstanceState?.getString(KEY_SAVED_URL)
        val intentUrl = intent?.getStringExtra(EXTRA_URL)?.trim().orEmpty()
        val persistedSession = if (savedInstanceState == null && !recovering) {
            TabSessionStore.load(applicationContext, maxTabs = tabManager.maxTabs)
        } else {
            null
        }

        val initialTabError = try {
            when {
                recovering -> {
                    TabSessionStore.clear(applicationContext)
                    tabManager.openNewTab(resolveHomepage(), activate = true)
                }
                !savedTabUrls.isNullOrEmpty() -> {
                    tabManager.restoreTabs(savedTabUrls, savedActiveIdx)
                }
                !restoreUrl.isNullOrBlank() -> {
                    tabManager.openNewTab(restoreUrl, activate = true)
                }
                UrlUtils.isBrowsableUrl(intentUrl) -> {
                    if (persistedSession != null && persistedSession.tabs.isNotEmpty()) {
                        val onlyDashboard = persistedSession.tabs.size == 1 &&
                            isDashboardOrAssetUrl(persistedSession.tabs.first().url)
                        if (onlyDashboard) {
                            tabManager.openNewTab(intentUrl, activate = true)
                        } else {
                            tabManager.restoreTabEntries(persistedSession.tabs, persistedSession.activeIndex)
                            openUrlInNewTab(intentUrl)
                        }
                    } else {
                        tabManager.openNewTab(intentUrl, activate = true)
                    }
                }
                persistedSession != null && persistedSession.tabs.isNotEmpty() -> {
                    tabManager.restoreTabEntries(persistedSession.tabs, persistedSession.activeIndex)
                    if (persistedSession.tabs.size > 1) {
                        Toast.makeText(
                            this,
                            getString(R.string.tabs_restored_toast, persistedSession.tabs.size),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    FirebaseInitializer.logEvent("tabs_session_restored", mapOf("count" to persistedSession.tabs.size))
                }
                else -> {
                    tabManager.openNewTab(resolveHomepage(), activate = true)
                }
            }
            null
        } catch (e: Exception) {
            e
        }
        if (initialTabError != null) {
            FirebaseInitializer.recordException(initialTabError)
            Toast.makeText(this, getString(R.string.error_webview_missing), Toast.LENGTH_LONG).show()
            finishSafely()
            return
        }

        webViewMemoryManager = WebViewMemoryManager(
            context = this,
            webView = webView,
            onEvictBackgroundTabs = { tabManager.evictAllBackgroundWebViews() }
        )
        webView.settings.mediaPlaybackRequiresUserGesture = webViewMemoryManager.isLowRamDevice

        virtualCursor = VirtualCursorController(rootLayout, ivCursor, webView, cursorRipple)
        virtualCursor.speedMultiplier = AppPreferences.getMouseSpeedMultiplier(this)
        virtualCursor.onCursorActivity = {
            if (isFullscreenMode) {
                if (ivCursor.y <= 10f) {
                    toggleFullscreen(false)
                }
            }
            resetInactivityTimer()
        }
        virtualCursor.onEscapeToToolbar = {
            if (isFullscreenMode) {
                toggleFullscreen(false)
            }
            urlInput.requestFocus()
        }

        setupNavigationButtons()
        setupFocusAnimations()
        setupBackHandler()
        updateNavButtonsState()
        setupBookmarkBarFlow()
        setupQuotaLedgerFlow()
        setupBookmarkBarAutoHide()
        updateGameModeAvailability(webView.url)

        applyDarkMode(isDarkModeActive, showToast = false)

        // Android TV defaults Virtual Mouse ON; touchscreens default cleanly to native touch
        val defaultMouseMode = InputHelper.isTelevision(this)
        setMouseMode(savedInstanceState?.getBoolean(KEY_MOUSE_MODE, defaultMouseMode) ?: defaultMouseMode)
        if (defaultMouseMode) {
            updateInputHint()
        }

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
                refreshActiveDownloadsCountAsync()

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
                                else -> {
                                    child.imageTintList = iconTint
                                }
                            }
                        }
                        is Button -> {
                            child.setBackgroundResource(btnBg)
                            child.setTextColor(
                                if (child.id == R.id.btnTabs && hasActiveWebView() && tabManager.tabCount() > 1) {
                                    accentColor
                                } else {
                                    ThemeHelper.getTextPrimaryColor(this)
                                }
                            )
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

        if (::tabSwitcherController.isInitialized) {
            tabSwitcherController.applyTheme()
        }
        if (::quickMenuController.isInitialized) {
            quickMenuController.applyTheme()
        }
        if (::findInPageController.isInitialized) {
            findInPageController.applyTheme()
        }
        if (::readerModeController.isInitialized) {
            readerModeController.applyTheme()
        }
        if (::sleepTimerController.isInitialized) {
            sleepTimerController.applyTheme()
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

        // Ensure dashboard.html reflects the active theme immediately across all open tabs
        if (hasActiveWebView()) {
            tabManager.forEachLiveWebView { _, wv ->
                wv.evaluateJavascript("if (typeof applyTheme === 'function') { applyTheme($isLight); }", null)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::inAppUpdateController.isInitialized) inAppUpdateController.resumeStalledUpdateIfNeeded()
        val latestTheme = AppPreferences.getAppTheme(this)
        if (currentAppliedTheme.isNotEmpty() && latestTheme != currentAppliedTheme) {
            currentAppliedTheme = latestTheme
            recreateSafely()
            return
        }
        if (::virtualCursor.isInitialized) {
            virtualCursor.speedMultiplier = AppPreferences.getMouseSpeedMultiplier(this)
        }
        if (hasActiveWebView()) {
            val darkPref = AppPreferences.isForceDarkModeEnabled(this)
            if (darkPref != isDarkModeActive) {
                applyDarkMode(darkPref, showToast = false)
            }
        }
        if (::tabManager.isInitialized) {
            tabManager.onResume()
        } else if (::webViewMemoryManager.isInitialized) {
            webViewMemoryManager.onResume()
        }
        resetInactivityTimer(force = true)
        updateUrlInputHint()
        refreshActiveDownloadsCountAsync()
        refreshQuickMenuIfVisible()
        if (hasStartedDeferredInit) {
            com.tdpham.navitvbrowser.util.UsageQuotaManager.startRealtimeSync(applicationContext)
        }
    }

    override fun onPause() {
        if (::virtualCursor.isInitialized) {
            virtualCursor.onPause()
        }
        if (::tabManager.isInitialized) {
            tabManager.onPause()
        } else if (::webViewMemoryManager.isInitialized) {
            webViewMemoryManager.onPause()
        }
        handler.removeCallbacks(autoFullscreenRunnable)
        super.onPause()
    }

    private fun exitFullscreenCustomView() {
        val activeCustomView = customView ?: return
        try {
            if (::customViewContainer.isInitialized) {
                customViewContainer.removeView(activeCustomView)
                customViewContainer.visibility = View.GONE
            }
            if (::webViewContainer.isInitialized) {
                webViewContainer.visibility = View.VISIBLE
            }
            if (::toolbarScroll.isInitialized) {
                toolbarScroll.visibility = if (isFullscreenMode) View.GONE else View.VISIBLE
            }
            customView = null
            customViewCallback?.onCustomViewHidden()
            customViewCallback = null
            if (::virtualCursor.isInitialized) {
                virtualCursor.showIfEnabled()
            }
        } catch (_: Exception) {
            customView = null
            customViewCallback = null
        }
    }

    override fun onStop() {
        ttsHelper?.stop()
        if (customView != null) {
            exitFullscreenCustomView()
        }
        persistTabSession()
        if (hasActiveWebView() &&
            com.tdpham.navitvbrowser.util.WebViewCacheManager.consumePendingDiskCacheFlush(applicationContext)
        ) {
            try {
                webView.clearCache(true)
            } catch (_: Exception) {}
        }
        if (::inAppUpdateController.isInitialized) inAppUpdateController.onStop()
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
        if (hasActiveWebView() && !isPrivateModeActive) {
            persistTabSession()
            outState.putStringArrayList(KEY_SAVED_TAB_URLS, tabManager.exportUrls())
            outState.putInt(KEY_SAVED_ACTIVE_TAB_INDEX, tabManager.activeIndex())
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
        if (::bookmarkBar.isInitialized) {
            bookmarkBar.animate().cancel()
        }
        if (::gameModeOverlay.isInitialized) {
            gameModeOverlay.animate().cancel()
        }
        if (::summaryOverlayContainer.isInitialized) {
            summaryOverlayContainer.findViewById<View>(R.id.cardSummary)?.animate()?.cancel()
        }
        if (::voiceOverlay.isInitialized) {
            voiceOverlay.animate().cancel()
        }
        if (::privateModeBanner.isInitialized) {
            privateModeBanner.animate().cancel()
        }
        if (::findInPageController.isInitialized) {
            findInPageController.cancelAnimations()
        }
        if (::readerModeController.isInitialized) {
            readerModeController.cancelAnimations()
        }
        if (::tabSwitcherController.isInitialized) {
            tabSwitcherController.cancelAnimations()
        }
        if (::quickMenuController.isInitialized) {
            quickMenuController.cancelAnimations()
        }
        if (::sleepTimerController.isInitialized) {
            sleepTimerController.destroy()
        }
        if (::tvInputHint.isInitialized) {
            tvInputHint.removeCallbacks(hideInputHintRunnable)
        }
        if (::phoneCompanionDialogHelper.isInitialized) {
            phoneCompanionDialogHelper.dismiss()
        }
        phoneCompanionServer?.stop()
        phoneCompanionServer = null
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

        if (!isChangingConfigurations && privateSessionPolicy.shouldAutoWipeOnTerminate()) {
            val liveViews = if (::tabManager.isInitialized) tabManager.getLiveWebViews() else emptyList()
            PrivateBrowsingCleaner.wipePrivateSessionData(applicationContext, liveViews)
            privateSessionPolicy.exitPrivateMode()
            isPrivateModeActive = false
        }
        trustedDashboardByTab.clear()
        appliedProgressAdBlockTabs.clear()
        if (::webViewMemoryManager.isInitialized) {
            webViewMemoryManager.destroy(destroyWebView = false)
        }
        if (::tabManager.isInitialized) {
            tabManager.destroyAll()
        }
        inAppUpdateDialogObserver?.dismissDialog()
        if (::inAppUpdateController.isInitialized) inAppUpdateController.onDestroy()
        super.onDestroy()
    }

    @Suppress("RestrictedApi")
    @SuppressLint("GestureBackNavigation")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::virtualCursor.isInitialized || !hasActiveWebView()) {
            return super.dispatchKeyEvent(event)
        }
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
                    val cursorAtTopEdge = !virtualCursor.isEnabled || ivCursor.y <= 16f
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
                    toggleQuickMenu()
                    return true
                }
                else -> {
                    if (!isAnyOverlayVisible() && !urlInput.hasFocus() && hasActiveWebView() && !isTrustedDashboardActive) {
                        val mediaCmd = WebMediaKeyController.mapKeyCodeToCommand(event.keyCode)
                        if (mediaCmd != null) {
                            dispatchWebMediaCommand(mediaCmd)
                            return true
                        }
                    }
                }
            }
        }

        val isOverlayActive = isAnyOverlayVisible()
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
            tvInputHint.text = getString(R.string.input_hint_mouse)
            tvInputHint.isVisible = true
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
            val wasCursorShowing = virtualCursor.isEnabled && ivCursor.visibility == View.VISIBLE
            virtualCursor.hideForPhysicalPointer()
            if (wasCursorShowing) {
                tvInputHint.text = getString(R.string.input_hint_touch)
                tvInputHint.isVisible = true
                tvInputHint.removeCallbacks(hideInputHintRunnable)
                tvInputHint.postDelayed(hideInputHintRunnable, 2000)
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun isAnyOverlayVisible(): Boolean {
        val summaryOpen = ::summaryOverlayContainer.isInitialized && summaryOverlayContainer.visibility == View.VISIBLE
        val voiceOpen = ::voiceOverlay.isInitialized && voiceOverlay.visibility == View.VISIBLE
        val tabsOpen = ::tabSwitcherController.isInitialized && tabSwitcherController.isVisible
        val menuOpen = ::quickMenuController.isInitialized && quickMenuController.isVisible
        val findOpen = ::findInPageController.isInitialized && findInPageController.isVisible
        val readerOpen = ::readerModeController.isInitialized && readerModeController.isVisible
        return summaryOpen || voiceOpen || tabsOpen || menuOpen || findOpen || readerOpen
    }

    private fun updateOverlayFocusContainment() {
        val mainContent = if (::toolbarScroll.isInitialized) toolbarScroll.parent as? ViewGroup else null
        if (mainContent == null) return
        val modalOpen =
            (::tabSwitcherController.isInitialized && tabSwitcherController.isVisible) ||
            (::quickMenuController.isInitialized && quickMenuController.isVisible) ||
            (::readerModeController.isInitialized && readerModeController.isVisible)
        mainContent.descendantFocusability = if (modalOpen) {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        } else {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        mainContent.importantForAccessibility = if (modalOpen) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    private fun refreshActiveDownloadsCountAsync() {
        if (isRefreshingDownloadsCount) return
        isRefreshingDownloadsCount = true
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                DownloadTracker.countActiveDownloads(applicationContext)
            }
            isRefreshingDownloadsCount = false
            if (isFinishing || isDestroyed) return@launch
            if (cachedActiveDownloadsCount != count) {
                cachedActiveDownloadsCount = count
                refreshQuickMenuIfVisible()
            }
        }
    }

    private fun handleActiveTabChanged(activeWv: WebView, fallbackUrl: String) {
        if (customView != null) {
            exitFullscreenCustomView()
        }
        if (::virtualCursor.isInitialized) {
            virtualCursor.setTargetWebView(activeWv)
        }
        if (::webViewMemoryManager.isInitialized) {
            webViewMemoryManager.setActiveWebView(activeWv)
        }
        lastExtractedPageText = ""
        aiRequestJob?.cancel()
        if (isGameModeActive) {
            toggleGameMode(false)
        }
        if (::readerModeController.isInitialized && readerModeController.isVisible) {
            readerModeController.hide(invokeDismissCallback = false)
            updateOverlayFocusContainment()
        }

        val currentUrl = activeWv.url?.takeIf { it.isNotBlank() } ?: fallbackUrl
        val isTrusted = isDashboardOrAssetUrl(currentUrl)
        isTrustedDashboardActive = isTrusted
        tabManager.activeTabId?.let { trustedDashboardByTab[it] = isTrusted }
        latestActivePageUrl = if (isTrustedDashboardActive) "" else currentUrl
        latestActivePageTitle = if (isTrustedDashboardActive) {
            getString(R.string.tabs_default_title)
        } else {
            activeWv.title?.takeIf { it.isNotBlank() } ?: UrlUtils.hostOf(currentUrl)
        }
        if (isDashboardOrAssetUrl(currentUrl)) {
            urlInput.setText("")
        } else {
            urlInput.setText(currentUrl)
        }

        val prog = activeWv.progress
        progressBar.progress = prog
        progressBar.isVisible = prog in 1..99

        lastNavBackState = null
        updateNavButtonsState()
        updateGameModeAvailability(currentUrl)
        applyDarkModeToWebView(activeWv, isDarkModeActive)

        val isLight = ThemeHelper.isLightTheme(this)
        activeWv.evaluateJavascript("if (typeof applyTheme === 'function') { applyTheme($isLight); }", null)
        if (::findInPageController.isInitialized) {
            findInPageController.rebindToActiveWebView()
        }
        refreshQuickMenuIfVisible()
    }

    private fun updateTabBadgeUi(summaries: List<BrowserTabSummary>) {
        if (::btnTabs.isInitialized) {
            val count = summaries.size.coerceAtLeast(1)
            btnTabs.text = count.toString()
            btnTabs.contentDescription = getString(R.string.nav_tabs, count)
            btnTabs.setTextColor(
                if (count > 1) ThemeHelper.getAccentColor(this) else ThemeHelper.getTextPrimaryColor(this)
            )
        }
        if (::tabSwitcherController.isInitialized) {
            tabSwitcherController.updateIfVisible(summaries, tabManager.maxTabs, closedTabStack.size())
        }
        refreshQuickMenuIfVisible()
    }

    private fun openNewBlankTab() {
        val homepage = resolveHomepage()
        val created = tabManager.openNewTab(homepage, title = getString(R.string.tabs_default_title), activate = true)
        if (created == null) {
            Toast.makeText(this, getString(R.string.tabs_limit_reached, tabManager.maxTabs), Toast.LENGTH_SHORT).show()
            return
        }
        if (isFullscreenMode) {
            toggleFullscreen(false)
        }
        urlInput.setText(if (isDashboardOrAssetUrl(homepage)) "" else homepage)
        webView.requestFocus()
        FirebaseInitializer.logEvent("tab_created", mapOf("count" to tabManager.tabCount()))
    }

    private fun openUrlInNewTab(targetUrl: String) {
        if (!UrlUtils.isBrowsableUrl(targetUrl)) return
        val host = UrlUtils.hostOf(targetUrl).ifBlank { getString(R.string.tabs_default_title) }
        val created = tabManager.openNewTab(targetUrl, title = host, activate = true)
        if (created != null) {
            Toast.makeText(this, getString(R.string.tabs_opened_toast, tabManager.tabCount()), Toast.LENGTH_SHORT).show()
            FirebaseInitializer.logEvent("tab_opened_link", mapOf("count" to tabManager.tabCount()))
        } else {
            // At tab cap: open gracefully in the current active tab
            webView.loadUrl(targetUrl)
        }
    }

    private fun closeTabWithHistory(tabId: String) {
        val summary = tabManager.getTabSummaries().firstOrNull { it.id == tabId }
        if (summary != null) {
            closedTabStack.push(summary.url, summary.title, isPrivate = isPrivateModeActive)
        }
        pageHostByTab.remove(tabId)
        trustedDashboardByTab.remove(tabId)
        appliedProgressAdBlockTabs.remove(tabId)
        EmbeddedAdBlocker.clearTab(tabId)
        tabManager.closeTab(tabId)
    }

    private fun reopenLastClosedTab() {
        val entry = closedTabStack.pop()
        if (entry == null) {
            Toast.makeText(this, R.string.tabs_no_closed_tabs, Toast.LENGTH_SHORT).show()
            return
        }
        val created = tabManager.openNewTab(entry.url, title = entry.title, activate = true)
        if (created == null) {
            // At tab cap: restore into active tab cleanly
            if (hasActiveWebView()) {
                webView.loadUrl(entry.url)
                urlInput.setText(if (isDashboardOrAssetUrl(entry.url)) "" else entry.url)
            }
        }
        if (isFullscreenMode) {
            toggleFullscreen(false)
        }
        Toast.makeText(this, getString(R.string.tabs_reopened_toast, entry.title), Toast.LENGTH_SHORT).show()
        FirebaseInitializer.logEvent("tab_reopened", mapOf("remaining" to closedTabStack.size()))
        refreshQuickMenuIfVisible()
    }

    private fun openTabSwitcher() {
        if (::quickMenuController.isInitialized && quickMenuController.isVisible) {
            quickMenuController.hide(invokeDismissCallback = false)
        }
        if (isFullscreenMode) {
            toggleFullscreen(false)
        }
        tabSwitcherController.show(tabManager.getTabSummaries(), tabManager.maxTabs, closedTabStack.size())
        updateOverlayFocusContainment()
    }

    private fun toggleQuickMenu() {
        if (!::quickMenuController.isInitialized) return
        if (quickMenuController.isVisible) {
            quickMenuController.hide()
            return
        }
        if (::tabSwitcherController.isInitialized && tabSwitcherController.isVisible) {
            tabSwitcherController.hide(invokeDismissCallback = false)
        }
        refreshActiveDownloadsCountAsync()
        quickMenuController.show(buildQuickMenuState())
        updateOverlayFocusContainment()
    }

    private fun refreshQuickMenuIfVisible() {
        if (::quickMenuController.isInitialized && quickMenuController.isVisible) {
            quickMenuController.refreshState(buildQuickMenuState())
        }
    }

    private fun buildQuickMenuState(): QuickMenuController.MenuState {
        val currentUrl = if (hasActiveWebView()) webView.url.orEmpty() else ""
        val isBrowsable = UrlUtils.isBrowsableUrl(currentUrl) && !isDashboardOrAssetUrl(currentUrl)
        val activeTabId = if (::tabManager.isInitialized) tabManager.activeTabId else null
        val pageHost = if (isBrowsable) EmbeddedAdBlocker.normalizeHost(UrlUtils.hostOf(currentUrl)) else ""
        val isAdBlockEnabled = AppPreferences.isBlockEmbeddedAdsEnabled(this)
        val isAdBlockPausedForSite = isBrowsable && pageHost.isNotEmpty() && EmbeddedAdBlocker.isHostAllowlisted(pageHost)
        val blockedCount = if (isBrowsable && activeTabId != null) EmbeddedAdBlocker.getBlockedCount(activeTabId) else 0
        return QuickMenuController.MenuState(
            canGoForward = hasActiveWebView() && webView.canGoForward(),
            isBookmarked = isCurrentPageBookmarked(currentUrl),
            isBrowsableWebPage = isBrowsable,
            remainingAiCredits = latestRemainingAiCredits,
            isVirtualMouseEnabled = ::virtualCursor.isInitialized && virtualCursor.isEnabled,
            isDesktopMode = isCurrentPageDesktopMode(),
            textZoomPercent = if (hasActiveWebView()) webView.settings.textZoom else 100,
            isFullscreen = isFullscreenMode,
            isForceDarkMode = isDarkModeActive,
            isGameModeActive = isGameModeActive,
            openTabCount = if (::tabManager.isInitialized) tabManager.tabCount() else 1,
            isPhoneCompanionActive = phoneCompanionServer?.isRunning == true,
            isPrivateMode = isPrivateModeActive,
            searchEngineName = AppPreferences.getSearchEngine(this).displayName,
            isAdBlockEnabled = isAdBlockEnabled,
            isAdBlockPausedForSite = isAdBlockPausedForSite,
            blockedAdsCount = blockedCount,
            closedTabCount = closedTabStack.size(),
            activeDownloadsCount = cachedActiveDownloadsCount,
            sleepTimerBadge = if (::sleepTimerController.isInitialized) sleepTimerController.getBadgeText() else null,
            isSiteDesktopSaved = isBrowsable && pageHost.isNotEmpty() && AppPreferences.hasSiteDesktopModeOverride(this, pageHost),
            isSiteZoomSaved = isBrowsable && pageHost.isNotEmpty() && AppPreferences.hasSiteTextZoomOverride(this, pageHost),
            hasSiteViewOverride = isBrowsable && pageHost.isNotEmpty() && AppPreferences.hasAnySiteViewOverride(this, pageHost)
        )
    }

    private fun openReaderMode() {
        if (!hasActiveWebView() || !::readerModeController.isInitialized) return
        val currentUrl = webView.url.orEmpty()
        if (!UrlUtils.isBrowsableUrl(currentUrl) || isDashboardOrAssetUrl(currentUrl)) {
            Toast.makeText(this, R.string.reader_mode_empty, Toast.LENGTH_SHORT).show()
            return
        }
        if (::quickMenuController.isInitialized && quickMenuController.isVisible) {
            quickMenuController.hide(invokeDismissCallback = false)
        }
        if (::findInPageController.isInitialized && findInPageController.isVisible) {
            findInPageController.hide(invokeDismissCallback = false)
        }
        readerModeController.showFromWebView(webView, currentUrl, webView.title.orEmpty())
        updateOverlayFocusContainment()
        FirebaseInitializer.logEvent("reader_mode_opened", mapOf("host" to UrlUtils.hostOf(currentUrl)))
    }

    private fun toggleAdBlockForCurrentSite() {
        if (!hasActiveWebView()) return
        val currentUrl = webView.url.orEmpty()
        if (!UrlUtils.isBrowsableUrl(currentUrl) || isDashboardOrAssetUrl(currentUrl)) return
        val host = EmbeddedAdBlocker.normalizeHost(UrlUtils.hostOf(currentUrl))
        if (host.isEmpty()) return

        val wasAllowed = AppPreferences.isHostAdBlockAllowed(this, host)
        if (wasAllowed) {
            AppPreferences.removeAdBlockAllowedHost(this, host)
            Toast.makeText(this, getString(R.string.adblock_site_resumed_toast, host), Toast.LENGTH_SHORT).show()
            FirebaseInitializer.logEvent("adblock_site_resumed", mapOf("host" to host))
        } else {
            AppPreferences.addAdBlockAllowedHost(this, host)
            Toast.makeText(this, getString(R.string.adblock_site_paused_toast, host), Toast.LENGTH_SHORT).show()
            FirebaseInitializer.logEvent("adblock_site_paused", mapOf("host" to host))
        }
        tabManager.activeTabId?.let { EmbeddedAdBlocker.resetBlockedCount(it) }
        webView.reload()
    }

    private fun persistTabSession() {
        if (!privateSessionPolicy.shouldPersistTabSession()) return
        if (!::tabManager.isInitialized || tabManager.tabCount() == 0) return
        TabSessionStore.save(
            context = applicationContext,
            tabs = tabManager.exportSessionEntries(),
            activeIndex = tabManager.activeIndex(),
            maxTabs = tabManager.maxTabs
        )
    }

    private fun updateUrlInputHint() {
        if (!::urlInput.isInitialized) return
        urlInput.hint = if (isPrivateModeActive) {
            getString(R.string.private_mode_url_hint)
        } else {
            val engine = AppPreferences.getSearchEngine(this)
            getString(R.string.url_hint_with_engine, engine.displayName)
        }
    }

    private fun togglePrivateMode() {
        if (isPrivateModeActive) {
            exitPrivateMode(restoreNormalSession = true)
        } else {
            enterPrivateMode()
        }
    }

    private fun enterPrivateMode() {
        if (!privateSessionPolicy.enterPrivateMode()) return
        // Snapshot the user's normal tabs in memory (works even if startup restore is disabled)
        if (::tabManager.isInitialized && tabManager.tabCount() > 0) {
            val entries = tabManager.exportSessionEntries()
            val activeIdx = tabManager.activeIndex()
            normalSessionBackup = entries to activeIdx
            TabSessionStore.save(
                context = applicationContext,
                tabs = entries,
                activeIndex = activeIdx,
                maxTabs = tabManager.maxTabs
            )
        }
        isPrivateModeActive = true
        trustedDashboardByTab.clear()
        appliedProgressAdBlockTabs.clear()
        privateModeBanner.animate().cancel()
        privateModeBanner.alpha = 0f
        privateModeBanner.visibility = View.VISIBLE
        privateModeBanner.animate().alpha(1f).setDuration(180L).start()
        updateUrlInputHint()
        rebuildPersonalDashboardCache(notifyWebViews = false)

        if (::tabManager.isInitialized) {
            tabManager.resetAllTabs()
            tabManager.openNewTab(resolveHomepage(), activate = true)
        }
        refreshQuickMenuIfVisible()
        showModeNotice(getString(R.string.private_mode_entered_toast))
        FirebaseInitializer.logEvent("private_mode_entered")
    }

    private fun exitPrivateMode(restoreNormalSession: Boolean) {
        val shouldWipe = privateSessionPolicy.exitPrivateMode()
        isPrivateModeActive = false
        trustedDashboardByTab.clear()
        appliedProgressAdBlockTabs.clear()
        privateModeBanner.animate().cancel()
        if (privateModeBanner.visibility == View.VISIBLE) {
            privateModeBanner.animate().alpha(0f).setDuration(140L).withEndAction {
                privateModeBanner.visibility = View.GONE
                privateModeBanner.alpha = 1f
            }.start()
        } else {
            privateModeBanner.visibility = View.GONE
        }
        updateUrlInputHint()

        val savedNormalBackup = normalSessionBackup
        normalSessionBackup = null

        val liveViews = if (::tabManager.isInitialized) tabManager.getLiveWebViews() else emptyList()
        if (shouldWipe) {
            PrivateBrowsingCleaner.wipePrivateSessionData(applicationContext, liveViews)
        }

        if (::tabManager.isInitialized) {
            tabManager.resetAllTabs()
            if (restoreNormalSession) {
                val backupTabs = savedNormalBackup?.first
                if (!backupTabs.isNullOrEmpty()) {
                    tabManager.restoreTabEntries(backupTabs, savedNormalBackup.second)
                } else {
                    val savedNormal = TabSessionStore.load(applicationContext, maxTabs = tabManager.maxTabs)
                    if (savedNormal != null && savedNormal.tabs.isNotEmpty()) {
                        tabManager.restoreTabEntries(savedNormal.tabs, savedNormal.activeIndex)
                    } else {
                        tabManager.openNewTab(resolveHomepage(), activate = true)
                    }
                }
            }
        }
        rebuildPersonalDashboardCache(notifyWebViews = true)
        refreshQuickMenuIfVisible()
        if (restoreNormalSession) {
            showModeNotice(getString(R.string.private_mode_exited_cleared_toast))
        }
        FirebaseInitializer.logEvent("private_mode_exited_wiped")
    }

    private fun showSearchEnginePickerDialog() {
        val engines = SearchEngine.entries
        val current = AppPreferences.getSearchEngine(this)
        val labels = engines.map { it.displayName }.toTypedArray()
        val checkedIndex = engines.indexOf(current).coerceAtLeast(0)

        androidx.appcompat.app.AlertDialog.Builder(this, ThemeHelper.getDialogTheme(this))
            .setTitle(R.string.settings_search_engine_title)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val chosen = engines[which]
                AppPreferences.setSearchEngine(this, chosen)
                updateUrlInputHint()
                refreshQuickMenuIfVisible()
                showModeNotice(getString(R.string.settings_search_engine_changed, chosen.displayName))
                FirebaseInitializer.logEvent("quick_menu_search_engine_changed", mapOf("engine" to chosen.id))
                (dialog as? androidx.appcompat.app.AlertDialog)?.dismissSafely() ?: dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openPhoneCompanionDialog() {
        val server = phoneCompanionServer ?: PhoneCompanionServer(
            pageInfoProvider = {
                val title = latestActivePageTitle.ifBlank { getString(R.string.app_name) }
                title to latestActivePageUrl
            },
            onCommandReceived = { cmd -> handlePhoneCompanionCommand(cmd) },
            onClientActivity = {
                if (!isFinishing && !isDestroyed && ::phoneCompanionDialogHelper.isInitialized) {
                    phoneCompanionDialogHelper.markPhoneConnected()
                }
            },
            searchEngineProvider = { AppPreferences.getSearchEngine(applicationContext) },
            strings = com.tdpham.navitvbrowser.companion.PhoneCompanionProtocol.CompanionStrings.fromContext(applicationContext)
        ).also { phoneCompanionServer = it }

        lifecycleScope.launch {
            val session = withContext(Dispatchers.IO) {
                if (server.isRunning) server.sessionInfo else server.start()
            }
            if (isFinishing || isDestroyed) return@launch
            refreshQuickMenuIfVisible()
            rebuildPersonalDashboardCache(notifyWebViews = true)
            if (session != null) {
                FirebaseInitializer.logEvent("phone_companion_started")
            }

            phoneCompanionDialogHelper.show(
                session = session,
                alreadyConnected = server.clientRequestCount > 0,
                onKeepActiveAndHide = {
                    Toast.makeText(this@MainActivity, R.string.companion_active_toast, Toast.LENGTH_SHORT).show()
                    refreshQuickMenuIfVisible()
                    rebuildPersonalDashboardCache(notifyWebViews = true)
                    if (hasActiveWebView()) webView.requestFocus()
                },
                onStopSession = {
                    phoneCompanionServer?.stop()
                    refreshQuickMenuIfVisible()
                    rebuildPersonalDashboardCache(notifyWebViews = true)
                    Toast.makeText(this@MainActivity, R.string.companion_stopped_toast, Toast.LENGTH_SHORT).show()
                    if (hasActiveWebView()) webView.requestFocus()
                }
            )
        }
    }

    private fun dispatchWebMediaCommand(command: WebMediaKeyController.MediaCommand) {
        if (!hasActiveWebView()) return
        val script = WebMediaKeyController.buildMediaControlScript(command)
        webView.evaluateJavascript(script) { raw ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val message = when (WebMediaKeyController.parseJsOutcome(raw)) {
                WebMediaKeyController.MediaOutcome.PLAYING -> getString(R.string.media_hud_playing)
                WebMediaKeyController.MediaOutcome.PAUSED -> getString(R.string.media_hud_paused)
                WebMediaKeyController.MediaOutcome.REWOUND -> getString(R.string.media_hud_rewound, WebMediaKeyController.SEEK_STEP_SECONDS)
                WebMediaKeyController.MediaOutcome.FORWARDED -> getString(R.string.media_hud_forwarded, WebMediaKeyController.SEEK_STEP_SECONDS)
                WebMediaKeyController.MediaOutcome.STOPPED -> getString(R.string.media_hud_stopped)
                WebMediaKeyController.MediaOutcome.NEXT -> getString(R.string.media_hud_next)
                WebMediaKeyController.MediaOutcome.PREVIOUS -> getString(R.string.media_hud_previous)
                WebMediaKeyController.MediaOutcome.NO_MEDIA -> null
            }
            if (message != null) {
                showModeNotice(message)
            }
        }
    }

    private fun rebuildPersonalDashboardCache(notifyWebViews: Boolean) {
        cachedPersonalDashboardJson = DashboardPersonalizer.buildPersonalDashboardJson(
            rawBookmarks = realBookmarks.map { it.title to it.url },
            rawHistory = recentHistoryItems.map { it.title to it.url },
            isPhoneCompanionLive = phoneCompanionServer?.isRunning == true,
            isPrivateMode = isPrivateModeActive
        )
        if (notifyWebViews && hasActiveWebView()) {
            tabManager.forEachLiveWebView { _, wv ->
                if (isDashboardOrAssetUrl(wv.url.orEmpty())) {
                    wv.evaluateJavascript("if (typeof refreshPersonalSection === 'function') { refreshPersonalSection(); }", null)
                }
            }
        }
    }

    private fun handlePhoneCompanionCommand(command: PhoneCompanionProtocol.CompanionCommand) {
        if (isFinishing || isDestroyed || !hasActiveWebView()) return
        if (::phoneCompanionDialogHelper.isInitialized && phoneCompanionDialogHelper.isShowing) {
            phoneCompanionDialogHelper.dismiss()
        }
        when (command) {
            is PhoneCompanionProtocol.CompanionCommand.OpenUrl -> {
                if (command.openInNewTab) {
                    openUrlInNewTab(command.resolvedUrl)
                } else {
                    if (isFullscreenMode) toggleFullscreen(false)
                    webView.loadUrl(command.resolvedUrl)
                    urlInput.setText(command.resolvedUrl)
                    webView.requestFocus()
                }
                val hostLabel = UrlUtils.hostOf(command.resolvedUrl).ifBlank { command.resolvedUrl }
                Toast.makeText(this, getString(R.string.companion_url_received_toast, hostLabel), Toast.LENGTH_SHORT).show()
                FirebaseInitializer.logEvent("phone_companion_url_opened", mapOf("new_tab" to command.openInNewTab))
            }
            is PhoneCompanionProtocol.CompanionCommand.TypeText -> {
                injectTextIntoActiveWebViewInput(command.text, command.submit)
                FirebaseInitializer.logEvent("phone_companion_text_sent")
            }
            is PhoneCompanionProtocol.CompanionCommand.RemoteAction -> {
                when (command.action) {
                    PhoneCompanionProtocol.ActionType.BACK -> if (webView.canGoBack()) webView.goBack()
                    PhoneCompanionProtocol.ActionType.FORWARD -> if (webView.canGoForward()) webView.goForward()
                    PhoneCompanionProtocol.ActionType.REFRESH -> webView.reload()
                    PhoneCompanionProtocol.ActionType.HOME -> {
                        val home = resolveHomepage()
                        webView.loadUrl(home)
                        urlInput.setText(if (isDashboardOrAssetUrl(home)) "" else home)
                    }
                    PhoneCompanionProtocol.ActionType.SCROLL_UP -> {
                        webView.evaluateJavascript("window.scrollBy({top: -Math.round(window.innerHeight * 0.72), behavior: 'smooth'});", null)
                    }
                    PhoneCompanionProtocol.ActionType.SCROLL_DOWN -> {
                        webView.evaluateJavascript("window.scrollBy({top: Math.round(window.innerHeight * 0.72), behavior: 'smooth'});", null)
                    }
                    PhoneCompanionProtocol.ActionType.FULLSCREEN -> toggleFullscreen(!isFullscreenMode)
                }
            }
        }
    }

    private fun injectTextIntoActiveWebViewInput(text: String, submit: Boolean) {
        if (!hasActiveWebView()) return
        val quotedText = JSONObject.quote(text)
        val submitFlag = if (submit) "true" else "false"
        val script = """
            (function() {
                var val = $quotedText;
                var shouldSubmit = $submitFlag;
                var el = document.activeElement;
                function isEditable(node) {
                    if (!node) return false;
                    var tag = (node.tagName || '').toLowerCase();
                    if (tag === 'textarea') return true;
                    if (tag === 'input') {
                        var t = (node.type || 'text').toLowerCase();
                        return t !== 'hidden' && t !== 'checkbox' && t !== 'radio' && t !== 'button' && t !== 'submit' && t !== 'file';
                    }
                    return !!node.isContentEditable;
                }
                if (!isEditable(el)) {
                    el = document.querySelector('input[type="search"]:not([disabled]), input[type="text"]:not([disabled]), input:not([type]):not([disabled]), textarea:not([disabled])');
                }
                if (!el) return 'no_target';
                el.focus();
                if (el.isContentEditable) {
                    el.textContent = val;
                } else {
                    var proto = el.tagName.toLowerCase() === 'textarea' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                    var setter = Object.getOwnPropertyDescriptor(proto, 'value');
                    if (setter && setter.set) {
                        setter.set.call(el, val);
                    } else {
                        el.value = val;
                    }
                }
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
                if (shouldSubmit) {
                    var keyOpts = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
                    el.dispatchEvent(new KeyboardEvent('keydown', keyOpts));
                    el.dispatchEvent(new KeyboardEvent('keyup', keyOpts));
                    if (el.form && typeof el.form.requestSubmit === 'function') {
                        try { el.form.requestSubmit(); } catch (e) { el.form.submit(); }
                    } else if (el.form) {
                        try { el.form.submit(); } catch (e) {}
                    }
                }
                return 'ok';
            })();
        """.trimIndent()

        webView.evaluateJavascript(script) { rawResult ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            if (rawResult?.contains("no_target") == true) {
                // Fallback: populate the browser URL/search bar so the user's text is never lost
                urlInput.setText(text)
                urlInput.setSelection(urlInput.text.length)
                Toast.makeText(this, R.string.companion_no_input_focused_toast, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, R.string.companion_text_sent_toast, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebViewInstance(targetWebView: WebView, tabId: String) {
        targetWebView.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(targetWebView.windowToken, 0)
            }
        }

        val settings: WebSettings = targetWebView.settings
        settings.javaScriptEnabled = true
        targetWebView.addJavascriptInterface(WebAppInterface(targetWebView, tabId), "AndroidApp")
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
        settings.mediaPlaybackRequiresUserGesture = ::webViewMemoryManager.isInitialized && webViewMemoryManager.isLowRamDevice
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.setSupportZoom(true)
        settings.setNeedInitialFocus(true)
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            settings.safeBrowsingEnabled = RemoteConfigHelper.isSafeBrowsingEnabled()
        }
        @Suppress("DEPRECATION")
        settings.saveFormData = privateSessionPolicy.shouldSaveFormData()
        runCatching {
            CookieManager.getInstance().setAcceptThirdPartyCookies(targetWebView, !isPrivateModeActive)
        }
        settings.userAgentString =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE)) {
            runCatching {
                WebViewCompat.setWebViewRenderProcessClient(
                    targetWebView,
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

        targetWebView.webViewClient = object : WebViewClient() {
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
                val pageHost = pageHostByTab[tabId]
                if (AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                    EmbeddedAdBlocker.shouldBlockRequestForHost(pageHost, request)
                ) {
                    EmbeddedAdBlocker.incrementBlockedCount(tabId)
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
                if (privateSessionPolicy.shouldRecordSiteActivity()) {
                    com.tdpham.navitvbrowser.util.SiteActivityTracker.recordVisit(applicationContext, url)
                }
                val urlStr = url.orEmpty()
                trustedDashboardByTab[tabId] = isDashboardOrAssetUrl(urlStr)
                appliedProgressAdBlockTabs.remove(tabId)
                if (::tabManager.isInitialized) {
                    tabManager.updateTabMetadata(tabId, url = urlStr)
                }

                val host = UrlUtils.hostOf(urlStr)
                val normalizedHost = EmbeddedAdBlocker.normalizeHost(host)
                if (normalizedHost.isNotEmpty() && !isDashboardOrAssetUrl(urlStr)) {
                    pageHostByTab[tabId] = normalizedHost
                } else {
                    pageHostByTab.remove(tabId)
                }
                EmbeddedAdBlocker.resetBlockedCount(tabId)

                if (host.isNotBlank() && !isDashboardOrAssetUrl(urlStr)) {
                    val savedZoom = AppPreferences.getSiteTextZoom(this@MainActivity, host)
                    view?.settings?.textZoom = savedZoom
                    val wantDesktop = AppPreferences.getSiteDesktopMode(this@MainActivity, host)
                    view?.let { applySiteDesktopSetting(it, wantDesktop) }
                } else {
                    view?.settings?.textZoom = 100
                    view?.let { applySiteDesktopSetting(it, true) }
                }

                val isActive = !::tabManager.isInitialized || tabManager.isTabActive(tabId)
                if (isActive) {
                    progressBar.isVisible = true
                    progressBar.progress = 0
                    isWebViewInputFocused = false
                    lastExtractedPageText = ""
                    aiRequestJob?.cancel()
                    if (::virtualCursor.isInitialized) {
                        virtualCursor.setHoveringInteractive(false)
                    }

                    val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
                    if (view != null) {
                        imm.hideSoftInputFromWindow(view.windowToken, 0)
                    }

                    if (isGameModeActive) {
                        toggleGameMode(false)
                    }
                    setGameModeButtonVisible(false)
                    updateNavButtonsState()
                }

                injectFocusStyle(view)
                injectGameModeBridge(view)

                if (AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                    !EmbeddedAdBlocker.isHostAllowlisted(pageHostByTab[tabId])
                ) {
                    view?.let { EmbeddedAdBlocker.applyDomCleanup(it) }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (isFinishing || isDestroyed) return
                val pageUrlStr = url.orEmpty()
                val title = view?.title
                if (::tabManager.isInitialized) {
                    val tabTitle = if (isDashboardOrAssetUrl(pageUrlStr)) {
                        getString(R.string.tabs_default_title)
                    } else {
                        title?.takeIf { it.isNotBlank() } ?: UrlUtils.hostOf(pageUrlStr).ifBlank { pageUrlStr }
                    }
                    tabManager.updateTabMetadata(tabId, url = pageUrlStr, title = tabTitle)
                }

                injectFocusStyle(view)
                injectGameModeBridge(view)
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

                val finishedHost = EmbeddedAdBlocker.normalizeHost(UrlUtils.hostOf(pageUrlStr))
                if (finishedHost.isNotEmpty() && !isDashboardOrAssetUrl(pageUrlStr)) {
                    pageHostByTab[tabId] = finishedHost
                } else {
                    pageHostByTab.remove(tabId)
                }

                if (AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                    !EmbeddedAdBlocker.isHostAllowlisted(pageHostByTab[tabId])
                ) {
                    view?.let { EmbeddedAdBlocker.applyDomCleanup(it) }
                }

                val isActive = !::tabManager.isInitialized || tabManager.isTabActive(tabId)
                val isTrustedFinished = isDashboardOrAssetUrl(pageUrlStr)
                trustedDashboardByTab[tabId] = isTrustedFinished
                if (isActive) {
                    isTrustedDashboardActive = isTrustedFinished
                    latestActivePageUrl = if (isTrustedDashboardActive) "" else pageUrlStr
                    latestActivePageTitle = if (isTrustedDashboardActive) {
                        getString(R.string.tabs_default_title)
                    } else {
                        title?.takeIf { it.isNotBlank() } ?: UrlUtils.hostOf(pageUrlStr)
                    }
                    if (isTrustedDashboardActive) {
                        view?.evaluateJavascript("if (typeof refreshPersonalSection === 'function') { refreshPersonalSection(); }", null)
                    }
                    progressBar.isVisible = false
                    if (!isViewInToolbarOrBookmarkBar(currentFocus) && !isAnyOverlayVisible()) {
                        view?.requestFocus()
                    }
                    if (::virtualCursor.isInitialized) {
                        virtualCursor.showIfEnabled()
                    }
                    updateGameModeAvailability(url)
                    if (::webViewMemoryManager.isInitialized) {
                        webViewMemoryManager.optimizeOnNavigation()
                    }
                    updateNavButtonsState()
                    if (UrlUtils.isBrowsableUrl(pageUrlStr)) {
                        if (isDashboardOrAssetUrl(pageUrlStr)) {
                            urlInput.setText("")
                        } else {
                            urlInput.setText(url)
                        }
                    }
                    refreshQuickMenuIfVisible()
                }

                val pageUrl = url
                if (privateSessionPolicy.shouldRecordHistory() &&
                    UrlUtils.isBrowsableUrl(pageUrlStr) &&
                    !title.isNullOrBlank() &&
                    pageUrl != null &&
                    !isDashboardOrAssetUrl(pageUrlStr)
                ) {
                    com.tdpham.navitvbrowser.util.SiteActivityTracker.recordVisit(applicationContext, pageUrl)
                    EngagementHelper.recordPageLoaded(this@MainActivity)
                    lifecycleScope.launch(Dispatchers.IO) {
                        historyRepo.addToHistory(title = title, url = pageUrl)
                    }
                    FirebaseInitializer.logEvent("page_view", mapOf("host" to UrlUtils.hostOf(pageUrl)))
                }
            }
        }

        val chromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                if (!title.isNullOrBlank() && ::tabManager.isInitialized) {
                    val currentUrl = view?.url.orEmpty()
                    val resolvedTitle = if (isDashboardOrAssetUrl(currentUrl)) {
                        getString(R.string.tabs_default_title)
                    } else {
                        title
                    }
                    tabManager.updateTabMetadata(tabId, title = resolvedTitle)
                }
            }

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
                            val pagePaused = EmbeddedAdBlocker.isHostAllowlisted(pageHostByTab[tabId])
                            val blockedByAdBlock = !pagePaused &&
                                AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                                EmbeddedAdBlocker.shouldBlockUrl(targetUrl)
                            if (blockedByAdBlock) {
                                EmbeddedAdBlocker.incrementBlockedCount(tabId)
                            } else {
                                openUrlInNewTab(targetUrl)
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
                            if (isHttpOrHttps && !isFinishing && !isDestroyed) {
                                val pagePaused = EmbeddedAdBlocker.isHostAllowlisted(pageHostByTab[tabId])
                                val blockedByAdBlock = !pagePaused &&
                                    AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                                    EmbeddedAdBlocker.shouldBlockUrl(targetUrl)
                                if (blockedByAdBlock) {
                                    EmbeddedAdBlocker.incrementBlockedCount(tabId)
                                } else {
                                    openUrlInNewTab(targetUrl)
                                }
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
                toolbarScroll.visibility = View.GONE
                bookmarkBar.visibility = View.GONE
                webViewContainer.visibility = View.GONE
                ivCursor.visibility = View.GONE
            }

            override fun onHideCustomView() {
                exitFullscreenCustomView()
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val isActive = !::tabManager.isInitialized || tabManager.isTabActive(tabId)
                if (isActive) {
                    progressBar.progress = newProgress
                    progressBar.isVisible = newProgress in 1..99
                    updateNavButtonsState()
                }

                if (newProgress >= 30 &&
                    appliedProgressAdBlockTabs.add(tabId) &&
                    AppPreferences.isBlockEmbeddedAdsEnabled(this@MainActivity) &&
                    !EmbeddedAdBlocker.isHostAllowlisted(pageHostByTab[tabId])
                ) {
                    view?.let { EmbeddedAdBlocker.applyDomCleanup(it) }
                }
            }
        }
        targetWebView.webChromeClient = chromeClient

        targetWebView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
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
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, fileName)
                    } else {
                        setDestinationInExternalFilesDir(this@MainActivity, android.os.Environment.DIRECTORY_DOWNLOADS, fileName)
                    }
                }
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                val downloadId = dm.enqueue(request)
                if (!isPrivateModeActive) {
                    DownloadTracker.recordDownload(
                        context = applicationContext,
                        id = downloadId,
                        title = fileName,
                        url = url,
                        mimeType = mimetype
                    )
                    refreshActiveDownloadsCountAsync()
                }
                Toast.makeText(this@MainActivity, getString(R.string.downloads_started_toast, fileName), Toast.LENGTH_SHORT).show()
                FirebaseInitializer.logEvent("download_started", mapOf("mime" to (mimetype ?: "unknown")))
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, getString(R.string.error_generic_app, e.message ?: getString(R.string.downloads_status_failed)), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun setupNavigationButtons() {
        btnVoiceSearch.setOnClickListener { startVoiceControl() }
        btnGameMode.setOnClickListener { toggleGameMode() }
        btnTabs.setOnClickListener { openTabSwitcher() }
        btnTabs.setOnLongClickListener {
            openNewBlankTab()
            true
        }
        btnQuickMenu.setOnClickListener { toggleQuickMenu() }

        btnBack.setOnClickListener {
            if (hasActiveWebView() && webView.canGoBack()) webView.goBack()
        }
        btnRefresh.setOnClickListener {
            if (hasActiveWebView()) webView.reload()
        }
        btnRefresh.setOnLongClickListener {
            if (hasActiveWebView()) {
                com.tdpham.navitvbrowser.util.ShareHelper.showPageQrDialog(this, webView.url, webView.title)
            }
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

    private fun bookmarkCurrentPage() {
        if (!hasActiveWebView()) return
        val url = (webView.url ?: urlInput.text.toString()).trim()
        if (!UrlUtils.isBrowsableUrl(url) || isDashboardOrAssetUrl(url)) return
        val title = webView.title.orEmpty().ifBlank { url }
        lifecycleScope.launch {
            val added = withContext(Dispatchers.IO) {
                bookmarkRepo.addBookmark(title = title, url = url)
            }
            val message = if (added) R.string.bookmark_saved else R.string.bookmark_exists
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            if (added) {
                refreshQuickMenuIfVisible()
                launch(Dispatchers.IO) {
                    BookmarkSyncManager.pushBookmark(applicationContext, BookmarkEntity(title = title, url = url))
                }
                EngagementHelper.recordBookmarkAdded(applicationContext)
                handleCoreOperationCompleted()
                FirebaseInitializer.logEvent("bookmark_added", mapOf("host" to UrlUtils.hostOf(url)))
            }
        }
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

                val includeHistory = privateSessionPolicy.shouldShowHistorySuggestions()

                // 1. Frequently visited sites from History database (skipped in Private Mode)
                if (includeHistory) {
                    val frequentHistory = historyRepo.searchFrequentSites(query, 3)
                    frequentHistory.forEach { h ->
                        val norm = normalize(h.url)
                        if (seenUrls.add(norm)) {
                            results.add(SearchSuggestion(h.title.ifBlank { h.url }, h.url, SuggestionType.FREQUENT))
                        }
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

                // 3. Search history from database (skipped in Private Mode)
                if (includeHistory) {
                    val matchingHistory = historyRepo.searchHistory(query, 4)
                    matchingHistory.forEach { h ->
                        val norm = normalize(h.url)
                        if (seenUrls.add(norm)) {
                            results.add(SearchSuggestion(h.title.ifBlank { h.url }, h.url, SuggestionType.HISTORY))
                        }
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
        return hasActiveWebView() && webView.settings.userAgentString?.contains("Windows NT") == true
    }

    private fun isCurrentPageBookmarked(urlOverride: String? = null): Boolean {
        val activeUrl = (urlOverride ?: if (hasActiveWebView()) webView.url else null)?.trim().orEmpty()
        if (activeUrl.isEmpty() || isDashboardOrAssetUrl(activeUrl)) return false
        return realBookmarks.any { it.url == activeUrl }
    }

    private fun applySiteDesktopSetting(targetWebView: WebView, wantDesktop: Boolean) {
        val settings = targetWebView.settings
        val currentlyDesktop = settings.userAgentString?.contains("Windows NT") == true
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
        if (!hasActiveWebView()) return
        val settings = webView.settings
        val isDesktop = settings.userAgentString?.contains("Windows NT") == true
        val nextDesktop = !isDesktop
        applySiteDesktopSetting(webView, nextDesktop)

        val host = EmbeddedAdBlocker.normalizeHost(UrlUtils.hostOf(webView.url.orEmpty()))
        val savedForSite = !isPrivateModeActive && host.isNotEmpty() && !isDashboardOrAssetUrl(webView.url.orEmpty())
        if (savedForSite) {
            AppPreferences.setSiteDesktopMode(this, host, nextDesktop)
            val toastRes = if (nextDesktop) R.string.site_desktop_saved_toast else R.string.site_mobile_saved_toast
            Toast.makeText(this, getString(toastRes, host), Toast.LENGTH_SHORT).show()
        } else {
            val msgRes = if (nextDesktop) R.string.nav_desktop_site_requested else R.string.nav_mobile_site_requested
            Toast.makeText(this, getString(msgRes), Toast.LENGTH_SHORT).show()
        }
        refreshQuickMenuIfVisible()
        webView.reload()
    }

    private fun cycleSiteTextZoom() {
        if (!hasActiveWebView()) return
        val currentUrl = webView.url.orEmpty()
        if (isDashboardOrAssetUrl(currentUrl)) return
        val host = EmbeddedAdBlocker.normalizeHost(UrlUtils.hostOf(currentUrl))
        val currentZoom = webView.settings.textZoom
        val nextZoom = when {
            currentZoom < 120 -> 125
            currentZoom < 145 -> 150
            currentZoom < 170 -> 175
            else -> 100
        }
        webView.settings.textZoom = nextZoom
        if (!isPrivateModeActive && host.isNotEmpty()) {
            AppPreferences.setSiteTextZoom(this, host, nextZoom)
            if (nextZoom == 100) {
                Toast.makeText(this, getString(R.string.site_zoom_changed, nextZoom), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, getString(R.string.site_zoom_saved_toast, nextZoom, host), Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, getString(R.string.site_zoom_changed, nextZoom), Toast.LENGTH_SHORT).show()
        }
    }

    private fun resetCurrentSiteView() {
        if (!hasActiveWebView()) return
        val currentUrl = webView.url.orEmpty()
        if (isDashboardOrAssetUrl(currentUrl)) return
        val host = EmbeddedAdBlocker.normalizeHost(UrlUtils.hostOf(currentUrl))
        if (host.isEmpty()) return
        AppPreferences.clearSitePreferencesForHost(this, host)
        webView.settings.textZoom = 100
        applySiteDesktopSetting(webView, true)
        Toast.makeText(this, getString(R.string.site_view_reset_toast, host), Toast.LENGTH_SHORT).show()
        refreshQuickMenuIfVisible()
        webView.reload()
    }

    private fun showSleepTimerDialog() {
        if (!::sleepTimerController.isInitialized) return
        val presets = SleepTimerMath.PRESET_MINUTES
        val labels = buildList {
            add(getString(R.string.sleep_timer_off))
            presets.forEach { mins ->
                add(getString(R.string.sleep_timer_minutes_option, mins))
            }
        }.toTypedArray()

        androidx.appcompat.app.AlertDialog.Builder(this, ThemeHelper.getDialogTheme(this))
            .setTitle(R.string.sleep_timer_dialog_title)
            .setItems(labels) { _, which ->
                if (which == 0) {
                    sleepTimerController.cancel()
                    Toast.makeText(this, R.string.sleep_timer_cancelled_toast, Toast.LENGTH_SHORT).show()
                    FirebaseInitializer.logEvent("sleep_timer_cancelled")
                } else {
                    val minutes = presets[which - 1]
                    sleepTimerController.start(minutes)
                    Toast.makeText(this, getString(R.string.sleep_timer_started_toast, minutes), Toast.LENGTH_SHORT).show()
                    FirebaseInitializer.logEvent("sleep_timer_started", mapOf("minutes" to minutes))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pauseAllWebMediaAndExitForSleepTimer() {
        val pauseJs = "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){m.pause();});}catch(e){}})();"
        if (::tabManager.isInitialized) {
            tabManager.getLiveWebViews().forEach { wv ->
                runCatching { wv.evaluateJavascript(pauseJs, null) }
            }
        }
        ttsHelper?.stop()
        FirebaseInitializer.logEvent("sleep_timer_expired")
        Toast.makeText(applicationContext, R.string.sleep_timer_expired_toast, Toast.LENGTH_LONG).show()
        finishSafely()
    }

    private fun updateMouseModeButtonUi(enabled: Boolean) {
        refreshQuickMenuIfVisible()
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
            tvInputHint.isVisible = false
        }
    }

    private fun updateInputHint() {
        tvInputHint.removeCallbacks(hideInputHintRunnable)
        tvInputHint.text = when {
            virtualCursor.isEnabled -> getString(R.string.input_hint_virtual_mouse)
            hasConnectedMouse() -> getString(R.string.input_hint_mouse)
            else -> getString(R.string.input_hint_default)
        }
        tvInputHint.isVisible = true
        tvInputHint.postDelayed(hideInputHintRunnable, 2200)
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

    private fun setupFocusAnimations() {
        FocusAnimationHelper.applyAll(
            btnBack, btnRefresh, btnHome, btnVoiceSearch,
            btnGameMode, btnTabs, btnQuickMenu,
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
            gameModeOverlay.animate()
                .alpha(0f)
                .setDuration(250)
                .withEndAction {
                    gameModeOverlay.visibility = View.GONE
                    gameModeOverlay.alpha = 1f
                }
                .start()
        }
    }

    private fun toggleGameMode(enabled: Boolean? = null) {
        if (!::virtualCursor.isInitialized) return
        val target = enabled ?: !isGameModeActive
        if (isGameModeActive == target) return
        isGameModeActive = target

        handler.removeCallbacks(hideGameModeHudRunnable)

        if (target) {
            mouseModeBeforeGameMode = virtualCursor.isEnabled
            virtualCursor.setEnabled(false)
            updateMouseModeButtonUi(false)
            btnGameMode.imageTintList = ColorStateList.valueOf(ThemeHelper.getAccentColor(this))
            gameModeOverlay.alpha = 1f
            gameModeOverlay.visibility = View.VISIBLE
            tvGameModeStatus.text = getString(R.string.game_mode_active_hint)
            handler.postDelayed(hideGameModeHudRunnable, 4000L)
            webView.requestFocus()
            Toast.makeText(this, R.string.game_mode_enabled, Toast.LENGTH_SHORT).show()
            FirebaseInitializer.logEvent("game_mode_enabled", null)
        } else {
            activeJoystickGameKey = null
            btnGameMode.imageTintList = ColorStateList.valueOf(ThemeHelper.getTextPrimaryColor(this))
            gameModeOverlay.visibility = View.GONE
            virtualCursor.setEnabled(mouseModeBeforeGameMode)
            updateMouseModeButtonUi(mouseModeBeforeGameMode)
            Toast.makeText(this, R.string.game_mode_disabled, Toast.LENGTH_SHORT).show()
            FirebaseInitializer.logEvent("game_mode_disabled", null)
        }
        refreshQuickMenuIfVisible()
    }

    private fun setGameModeButtonVisible(visible: Boolean) {
        btnGameMode.visibility = if (visible) View.VISIBLE else View.GONE
        btnVoiceSearch.nextFocusRightId = if (visible) R.id.btnGameMode else R.id.btnTabs
        btnTabs.nextFocusLeftId = if (visible) R.id.btnGameMode else R.id.btnVoiceSearch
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
                if (::quickMenuController.isInitialized && quickMenuController.isVisible) {
                    quickMenuController.hide()
                    return
                }
                if (::readerModeController.isInitialized && readerModeController.isVisible) {
                    readerModeController.hide()
                    return
                }
                if (::findInPageController.isInitialized && findInPageController.isVisible) {
                    findInPageController.hide()
                    return
                }
                if (::tabSwitcherController.isInitialized && tabSwitcherController.isVisible) {
                    tabSwitcherController.hide()
                    return
                }
                if (summaryOverlayContainer.visibility == View.VISIBLE) {
                    dismissSummaryOverlay()
                    return
                }
                if (voiceOverlay.visibility == View.VISIBLE) {
                    isVoiceListening = false
                    speechRecognizer?.cancel()
                    hideVoiceOverlay()
                    if (hasActiveWebView()) webView.requestFocus()
                    return
                }
                if (customView != null) {
                    exitFullscreenCustomView()
                    return
                }
                if (isFullscreenMode) {
                    toggleFullscreen(false)
                    resetInactivityTimer()
                    btnQuickMenu.requestFocus()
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
        val url = if (input.startsWith(TRUSTED_ASSET_PREFIX)) {
            input
        } else {
            UrlUtils.resolveInput(input, AppPreferences.getSearchEngine(this))
        }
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
     * Single source of truth for the injected dark stylesheet. Page loads and the toolbar toggle
     * previously injected two different stylesheets with different ids, so turning dark mode off
     * only removed one of them and the page stayed dark.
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
                style.innerHTML = 'html, body { background-color: #121212 !important; color: #e6e6e6 !important; } p, span, h1, h2, h3, h4, h5, h6, li, td, th { color: #e6e6e6 !important; } a { color: #82b1ff !important; } input, textarea, select { background: #242424 !important; color: #ffffff !important; }';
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
        if (!hasActiveWebView()) return
        val canGoBack = webView.canGoBack()
        if (lastNavBackState == canGoBack) return
        lastNavBackState = canGoBack

        btnBack.isEnabled = canGoBack
        btnBack.alpha = if (canGoBack) 1.0f else 0.4f
        btnBack.nextFocusRightId = R.id.btnRefresh
        btnRefresh.nextFocusLeftId = if (canGoBack) R.id.btnBack else View.NO_ID
    }

    private fun setupBookmarkBarFlow() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    bookmarkRepo.getAllBookmarks().collectLatest { list ->
                        realBookmarks = list
                        refreshQuickMenuIfVisible()
                        rebuildPersonalDashboardCache(notifyWebViews = true)
                        if (urlInput.text.isNullOrBlank() || !urlInput.hasFocus()) {
                            populateBookmarkBar(list)
                        }
                    }
                }
                launch {
                    historyRepo.getRecentHistory(limit = 20).collectLatest { list ->
                        recentHistoryItems = list
                        rebuildPersonalDashboardCache(notifyWebViews = true)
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
                        latestRemainingAiCredits = snap.remainingCredits
                        refreshQuickMenuIfVisible()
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

    private fun dismissSummaryOverlay() {
        aiRequestJob?.cancel()
        ttsHelper?.stop()
        if (!::summaryOverlayContainer.isInitialized || summaryOverlayContainer.visibility != View.VISIBLE) return
        val card = summaryOverlayContainer.findViewById<View>(R.id.cardSummary)
        if (card != null) {
            card.animate().cancel()
            card.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(140L).withEndAction {
                summaryOverlayContainer.visibility = View.GONE
                card.alpha = 1f
                card.scaleX = 1f
                card.scaleY = 1f
                if (hasActiveWebView()) webView.requestFocus()
            }.start()
        } else {
            summaryOverlayContainer.visibility = View.GONE
            if (hasActiveWebView()) webView.requestFocus()
        }
    }

    private fun showVoiceOverlay() {
        if (!::voiceOverlay.isInitialized) return
        voiceOverlay.animate().cancel()
        voiceOverlay.alpha = 0f
        voiceOverlay.translationY = -12f * resources.displayMetrics.density
        voiceOverlay.visibility = View.VISIBLE
        voiceOverlay.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(160L)
            .start()
    }

    private fun hideVoiceOverlay() {
        if (!::voiceOverlay.isInitialized || voiceOverlay.visibility != View.VISIBLE) return
        voiceOverlay.animate().cancel()
        voiceOverlay.animate()
            .alpha(0f)
            .translationY(-10f * resources.displayMetrics.density)
            .setDuration(130L)
            .withEndAction {
                voiceOverlay.visibility = View.GONE
                voiceOverlay.alpha = 1f
                voiceOverlay.translationY = 0f
            }
            .start()
    }

    private fun isViewInToolbarOrBookmarkBar(view: View?): Boolean {
        var current: View? = view
        while (current != null) {
            if (current.id == R.id.toolbarScroll ||
                current.id == R.id.toolbarContainer ||
                current.id == R.id.bookmarkBar ||
                current.id == R.id.privateModeBanner ||
                current.id == R.id.sleepTimerBanner
            ) {
                return true
            }
            val parent = current.parent
            current = if (parent is View) parent else null
        }
        return false
    }

    private fun applyDarkModeToWebView(targetWebView: WebView, enabled: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            try {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(targetWebView.settings, enabled)
            } catch (_: Exception) {}
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            try {
                @Suppress("DEPRECATION")
                WebSettingsCompat.setForceDark(
                    targetWebView.settings,
                    if (enabled) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
                )
            } catch (_: Exception) {}
        }

        val currentUrl = targetWebView.url.orEmpty()
        if (!isDashboardOrAssetUrl(currentUrl) &&
            !WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        ) {
            targetWebView.evaluateJavascript(darkModeScript(enabled), null)
        } else {
            targetWebView.evaluateJavascript(darkModeScript(false), null)
        }
    }

    private fun applyDarkMode(enabled: Boolean, showToast: Boolean = true) {
        isDarkModeActive = enabled
        AppPreferences.setForceDarkModeEnabled(this, enabled)

        if (hasActiveWebView()) {
            tabManager.forEachLiveWebView { _, wv ->
                applyDarkModeToWebView(wv, enabled)
            }
        }
        refreshQuickMenuIfVisible()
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
        showVoiceOverlay()
        tvVoiceStatus.text = getString(R.string.voice_search_prompt)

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
                        hideVoiceOverlay()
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
                        hideVoiceOverlay()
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
            hideVoiceOverlay()
            Toast.makeText(this, getString(R.string.voice_error_speech, e.message.orEmpty()), Toast.LENGTH_SHORT).show()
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
            lower == "new tab" || lower == "open new tab" -> {
                openNewBlankTab()
            }
            lower == "tabs" || lower == "show tabs" || lower == "switch tab" -> {
                openTabSwitcher()
            }
            lower == "close tab" -> {
                tabManager.activeTabId?.let { closeTabWithHistory(it) }
            }
            lower == "reopen tab" || lower == "undo close tab" || lower == "restore tab" -> {
                reopenLastClosedTab()
            }
            lower == "downloads" || lower == "open downloads" || lower == "show downloads" -> {
                startActivity(Intent(this, DownloadsActivity::class.java))
            }
            lower == "menu" || lower == "quick menu" || lower == "open menu" -> {
                toggleQuickMenu()
            }
            lower == "find in page" -> {
                if (hasActiveWebView()) findInPageController.show()
            }
            lower == "reader mode" || lower == "read mode" || lower == "reading mode" -> {
                openReaderMode()
            }
            lower.startsWith("find ") && lower.length > 5 -> {
                if (hasActiveWebView()) findInPageController.show(command.trim().substring(5).trim())
            }
            lower == "private mode" || lower == "incognito" || lower == "start private mode" -> {
                if (!isPrivateModeActive) enterPrivateMode() else showModeNotice(getString(R.string.private_mode_title))
            }
            lower == "exit private mode" || lower == "close private mode" || lower == "stop private mode" -> {
                if (isPrivateModeActive) exitPrivateMode(restoreNormalSession = true)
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
            lower == "sleep timer" || lower == "set sleep timer" -> {
                showSleepTimerDialog()
            }
            lower == "cancel sleep timer" || lower == "stop sleep timer" -> {
                if (::sleepTimerController.isInitialized && sleepTimerController.isActive) {
                    sleepTimerController.cancel()
                    Toast.makeText(this, R.string.sleep_timer_cancelled_toast, Toast.LENGTH_SHORT).show()
                }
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
            lower == "send from phone" || lower == "phone remote" || lower == "pair phone" || lower == "type from phone" -> {
                openPhoneCompanionDialog()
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

    private fun injectInputFocusListeners(view: WebView?) {
        val js = """
            (function() {
                if (!window.__tvnavFocusDelegated) {
                    window.__tvnavFocusDelegated = true;
                    function isEditable(el) {
                        if (!el || !el.tagName) return false;
                        var tag = el.tagName.toUpperCase();
                        return tag === 'INPUT' || tag === 'TEXTAREA' || !!el.isContentEditable;
                    }
                    document.addEventListener('focusin', function(e) {
                        if (isEditable(e.target) && window.AndroidApp) {
                            window.AndroidApp.onInputFocused();
                        }
                    }, true);
                    document.addEventListener('focusout', function(e) {
                        if (isEditable(e.target) && window.AndroidApp) {
                            window.AndroidApp.onInputBlurred();
                        }
                    }, true);
                }
                if (!window.__tvnavMagnetBound) {
                    window.__tvnavMagnetBound = true;
                    window.__tvnavLastHover = null;
                    document.addEventListener('mouseover', function(e) {
                        var t = e.target;
                        var clickable = !!(t && t.closest && t.closest('a, button, input, select, textarea, [role="button"], [onclick]'));
                        if (window.__tvnavLastHover !== clickable) {
                            window.__tvnavLastHover = clickable;
                            if (window.AndroidApp && window.AndroidApp.onInteractiveHover) {
                                window.AndroidApp.onInteractiveHover(clickable);
                            }
                        }
                    }, { passive: true });
                }
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    private fun toggleFullscreen(enabled: Boolean) {
        if (isFullscreenMode == enabled) return
        isFullscreenMode = enabled

        toolbarScroll.visibility = if (enabled) View.GONE else View.VISIBLE
        if (enabled) {
            bookmarkBar.visibility = View.GONE
        }

        if (!enabled) {
            resetInactivityTimer(force = true)
        }
        refreshQuickMenuIfVisible()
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
            if (!isFullscreenMode && !isEditing && !isAnyOverlayVisible()) {
                handler.postDelayed(autoFullscreenRunnable, autoFullscreenDelayMs)
            }
        }
    }

    inner class WebAppInterface(
        private val ownerWebView: WebView,
        private val ownerTabId: String
    ) {
        private fun isOwnerTrusted(): Boolean = trustedDashboardByTab[ownerTabId] == true

        @android.webkit.JavascriptInterface
        fun onInputFocused() {
            runOnUiThread {
                if (!isFinishing && !isDestroyed && hasActiveWebView() && ownerWebView === webView) {
                    isWebViewInputFocused = true
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun onInputBlurred() {
            runOnUiThread {
                if (!isFinishing && !isDestroyed && hasActiveWebView() && ownerWebView === webView) {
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
            return if (isOwnerTrusted()) {
                com.tdpham.navitvbrowser.data.PortalSuggestionsManager.getSuggestionsJson(this@MainActivity)
            } else {
                "[]"
            }
        }

        /**
         * The bridge is registered for every page, so any website could call the navigation methods.
         * Only the bundled dashboard (loaded from app assets) in the owning active WebView is allowed to trigger them.
         */
        private fun runIfTrustedPage(action: () -> Unit) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed &&
                    hasActiveWebView() &&
                    ownerWebView === webView &&
                    ownerWebView.url.orEmpty().startsWith(TRUSTED_ASSET_PREFIX)
                ) {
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
                if (!isFinishing && !isDestroyed && hasActiveWebView() && ownerWebView === webView && ::virtualCursor.isInitialized) {
                    virtualCursor.setHoveringInteractive(hovering)
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun openPhoneCompanion() {
            runIfTrustedPage {
                openPhoneCompanionDialog()
            }
        }

        @android.webkit.JavascriptInterface
        fun getPersonalDashboardJson(): String {
            return if (isOwnerTrusted()) cachedPersonalDashboardJson else "{}"
        }

        @android.webkit.JavascriptInterface
        fun getDashboardLabelsJson(): String {
            if (!isOwnerTrusted()) return "{}"
            return DashboardPersonalizer.buildLabelsJson(
                mapOf(
                    "quickSearch" to getString(R.string.dashboard_quick_search_label),
                    "allPortals" to getString(R.string.dashboard_all_portals),
                    "phoneTitle" to getString(R.string.dashboard_phone_title),
                    "phoneSubtitle" to getString(R.string.dashboard_phone_subtitle),
                    "phoneAction" to getString(R.string.dashboard_phone_action),
                    "phoneLive" to getString(R.string.menu_status_live),
                    "favoritesTitle" to getString(R.string.dashboard_favorites_title),
                    "favoritesBadge" to getString(R.string.dashboard_favorites_badge),
                    "favoritesManage" to getString(R.string.dashboard_favorites_manage),
                    "recentsTitle" to getString(R.string.dashboard_recents_title),
                    "recentsBadge" to getString(R.string.dashboard_recents_badge),
                    "recentsManage" to getString(R.string.history),
                    "privateTitle" to getString(R.string.private_mode_title),
                    "privateSubtitle" to getString(R.string.private_mode_dashboard_subtitle)
                )
            )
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
        val progressToast = Toast.makeText(this, getString(R.string.ai_summarizing), Toast.LENGTH_LONG)
        progressToast.show()
        val requestUrl = url

        webView.evaluateJavascript(js) { extractedText ->
            if (isFinishing || isDestroyed || webView.url != requestUrl) {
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
                progressToast.cancel()
                Toast.makeText(applicationContext, getString(R.string.ai_error_empty), Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }

            val truncatedText = if (cleanText.length > 4000) cleanText.take(4000) + "..." else cleanText
            lastExtractedPageText = truncatedText

            aiRequestJob?.cancel()
            aiRequestJob = lifecycleScope.launch {
                try {
                    val result = AiHelper.getSummaryDetailed(this@MainActivity, truncatedText)
                    if (isFinishing || isDestroyed || webView.url != requestUrl) return@launch

                    result.onSuccess { response ->
                        EngagementHelper.recordAiSummary(this@MainActivity)
                        handleCoreOperationCompleted()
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
            val progressToast = Toast.makeText(this, getString(R.string.ai_asking_question), Toast.LENGTH_SHORT)
            progressToast.show()
            aiRequestJob = lifecycleScope.launch {
                try {
                    val result = AiHelper.askPageQuestionDetailed(this@MainActivity, question, pageText)
                    if (isFinishing || isDestroyed || webView.url.orEmpty() != requestUrl) return@launch
                    result.onSuccess { response ->
                        handleCoreOperationCompleted()
                        lastSummaryTier = response.usedTier
                        val formattedAnswer = getString(R.string.ai_question_answer_format, question, response.text)
                        showSummaryDialog(formattedAnswer, response.usedTier)
                    }.onFailure {
                        Toast.makeText(applicationContext, getString(R.string.ai_error_generic), Toast.LENGTH_SHORT).show()
                    }
                } finally {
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
        tvSummaryContent.text = summary
        refreshAiQuotaOverlayUi(usedTier)
        summaryOverlayContainer.visibility = View.VISIBLE
        val card = summaryOverlayContainer.findViewById<View>(R.id.cardSummary)
        if (card != null) {
            card.alpha = 0f
            card.scaleX = 0.92f
            card.scaleY = 0.92f
            card.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .start()
        }
        btnSpeakSummary.requestFocus()
    }

    private fun handleCoreOperationCompleted() {
        // Silently track completed actions without interrupting browsing with modal milestone dialogs.
        com.tdpham.navitvbrowser.util.DonationManager.recordCoreOperation(this)
    }

    override fun onStart() {
        super.onStart()
        if (::inAppUpdateController.isInitialized) inAppUpdateController.onStart()
    }
}
