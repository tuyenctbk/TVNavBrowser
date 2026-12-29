package com.tdpham.navitvbrowser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.tdpham.navitvbrowser.R

/**
 * Self-contained controller for the right-side Slide-Out Quick Menu.
 * Houses secondary page, view, and library actions cleanly off the main 6-icon toolbar.
 */
class QuickMenuController(
    private val context: Context,
    private val overlay: FrameLayout,
    private val callbacks: Callbacks
) {

    data class MenuState(
        val canGoForward: Boolean,
        val isBookmarked: Boolean,
        val isBrowsableWebPage: Boolean,
        val remainingAiCredits: Int,
        val isVirtualMouseEnabled: Boolean,
        val isDesktopMode: Boolean,
        val textZoomPercent: Int,
        val isFullscreen: Boolean,
        val isForceDarkMode: Boolean,
        val isGameModeActive: Boolean,
        val openTabCount: Int,
        val isPhoneCompanionActive: Boolean = false,
        val isPrivateMode: Boolean = false,
        val searchEngineName: String = com.tdpham.navitvbrowser.util.SearchEngine.DEFAULT.displayName,
        val isAdBlockEnabled: Boolean = true,
        val isAdBlockPausedForSite: Boolean = false,
        val blockedAdsCount: Int = 0,
        val closedTabCount: Int = 0,
        val activeDownloadsCount: Int = 0,
        val sleepTimerBadge: String? = null,
        val isSiteDesktopSaved: Boolean = false,
        val isSiteZoomSaved: Boolean = false,
        val hasSiteViewOverride: Boolean = false
    )

    interface Callbacks {
        fun onNewTab()
        fun onReopenClosedTab()
        fun onTogglePrivateMode()
        fun onToggleAdBlockForSite()
        fun onOpenReaderMode()
        fun onFindInPage()
        fun onChooseSearchEngine()
        fun onForward()
        fun onToggleBookmark()
        fun onSaveReadLater()
        fun onSummarizePage()
        fun onOpenPhoneCompanion()
        fun onShareQr()
        fun onToggleVirtualMouse()
        fun onToggleDesktopMode()
        fun onCycleTextZoom()
        fun onResetSiteView()
        fun onOpenSleepTimer()
        fun onToggleFullscreen()
        fun onToggleDarkMode()
        fun onToggleGameMode()
        fun onOpenBookmarks()
        fun onOpenReadLater()
        fun onOpenDownloads()
        fun onOpenHistory()
        fun onOpenSettings()
        fun onDismissed()
    }

    private data class MenuActionItem(
        @param:DrawableRes val iconRes: Int,
        val label: String,
        val badgeText: String? = null,
        val badgeHighlighted: Boolean = false,
        val enabled: Boolean = true,
        val keepMenuOpen: Boolean = false,
        val onClick: () -> Unit
    )

    private val drawer: View = overlay.findViewById(R.id.quickMenuDrawer)
    private val tvTitle: TextView = overlay.findViewById(R.id.tvQuickMenuTitle)
    private val btnClose: ImageButton = overlay.findViewById(R.id.btnCloseQuickMenu)
    private val scrollView: ScrollView = overlay.findViewById(R.id.quickMenuScroll)
    private val itemsContainer: LinearLayout = overlay.findViewById(R.id.quickMenuItemsContainer)

    private var lastState: MenuState? = null
    var onVisibilityChanged: (() -> Unit)? = null

    val isVisible: Boolean
        get() = overlay.visibility == View.VISIBLE

    init {
        FocusAnimationHelper.apply(btnClose)
        overlay.setOnClickListener { hide() }
        drawer.setOnClickListener { /* consume click inside drawer */ }
        btnClose.setOnClickListener { hide() }
    }

    fun show(state: MenuState) {
        lastState = state
        renderItems(state)
        applyTheme()

        overlay.visibility = View.VISIBLE
        onVisibilityChanged?.invoke()
        drawer.animate().cancel()
        val slideDistance = 360f * context.resources.displayMetrics.density
        drawer.translationX = slideDistance
        drawer.alpha = 0f
        drawer.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(190L)
            .start()

        focusFirstEnabledRow()
    }

    fun refreshState(state: MenuState) {
        if (state == lastState) return
        lastState = state
        if (isVisible) {
            val hadFocus = overlay.hasFocus()
            val closeHadFocus = btnClose.hasFocus()
            val focusedIndex = if (hadFocus && !closeHadFocus) {
                var idx = -1
                for (i in 0 until itemsContainer.childCount) {
                    if (itemsContainer.getChildAt(i).hasFocus()) {
                        idx = i
                        break
                    }
                }
                idx
            } else -1
            val savedScrollY = scrollView.scrollY

            renderItems(state)

            scrollView.post {
                scrollView.scrollTo(0, savedScrollY)
            }
            if (hadFocus) {
                if (closeHadFocus) {
                    btnClose.requestFocus()
                } else if (focusedIndex >= 0 && itemsContainer.childCount > 0) {
                    val targetIdx = focusedIndex.coerceIn(0, itemsContainer.childCount - 1)
                    val target = itemsContainer.getChildAt(targetIdx)
                    if (target.isFocusable && target.isEnabled) {
                        target.requestFocus()
                    } else {
                        // Search outward for nearest focusable enabled row
                        var restored = false
                        var offset = 1
                        while (targetIdx - offset >= 0 || targetIdx + offset < itemsContainer.childCount) {
                            val down = targetIdx + offset
                            if (down < itemsContainer.childCount) {
                                val v = itemsContainer.getChildAt(down)
                                if (v.isFocusable && v.isEnabled) {
                                    v.requestFocus()
                                    restored = true
                                    break
                                }
                            }
                            val up = targetIdx - offset
                            if (up >= 0) {
                                val v = itemsContainer.getChildAt(up)
                                if (v.isFocusable && v.isEnabled) {
                                    v.requestFocus()
                                    restored = true
                                    break
                                }
                            }
                            offset++
                        }
                        if (!restored) focusFirstEnabledRow()
                    }
                } else {
                    focusFirstEnabledRow()
                }
            }
        }
    }

    fun hide(invokeDismissCallback: Boolean = true) {
        if (overlay.visibility != View.VISIBLE) return
        drawer.animate().cancel()
        val slideDistance = 360f * context.resources.displayMetrics.density
        drawer.animate()
            .translationX(slideDistance)
            .alpha(0f)
            .setDuration(150L)
            .withEndAction {
                overlay.visibility = View.GONE
                drawer.translationX = 0f
                drawer.alpha = 1f
                onVisibilityChanged?.invoke()
                if (invokeDismissCallback) callbacks.onDismissed()
            }
            .start()
    }

    fun cancelAnimations() {
        drawer.animate().cancel()
    }

    fun applyTheme() {
        val btnBg = ThemeHelper.getToolbarButtonBackground(context)
        val textPrimary = ThemeHelper.getTextPrimaryColor(context)
        val accent = ThemeHelper.getAccentColor(context)

        drawer.setBackgroundResource(ThemeHelper.getOverlayCardBackground(context))
        tvTitle.setTextColor(accent)
        btnClose.setBackgroundResource(btnBg)
        btnClose.imageTintList = ColorStateList.valueOf(textPrimary)

        lastState?.let { if (isVisible) renderItems(it) }
    }

    private fun renderItems(state: MenuState) {
        itemsContainer.removeAllViews()

        val onText = context.getString(R.string.menu_status_on)
        val offText = context.getString(R.string.menu_status_off)

        // Section 1: Page & AI Tools
        addSectionHeader(context.getString(R.string.menu_section_page))
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_private,
                label = context.getString(R.string.menu_private_mode),
                badgeText = if (state.isPrivateMode) onText else offText,
                badgeHighlighted = state.isPrivateMode,
                onClick = { callbacks.onTogglePrivateMode() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_phone_remote,
                label = context.getString(R.string.menu_send_from_phone),
                badgeText = if (state.isPhoneCompanionActive) context.getString(R.string.menu_status_live) else null,
                badgeHighlighted = state.isPhoneCompanionActive,
                onClick = { callbacks.onOpenPhoneCompanion() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_add,
                label = context.getString(R.string.tabs_new_tab),
                badgeText = "${state.openTabCount}",
                onClick = { callbacks.onNewTab() }
            )
        )
        if (state.closedTabCount > 0) {
            addActionRow(
                MenuActionItem(
                    iconRes = R.drawable.ic_nav_restore,
                    label = context.getString(R.string.tabs_reopen_closed),
                    badgeText = "${state.closedTabCount}",
                    badgeHighlighted = true,
                    onClick = { callbacks.onReopenClosedTab() }
                )
            )
        }
        if (state.canGoForward) {
            addActionRow(
                MenuActionItem(
                    iconRes = R.drawable.ic_nav_forward,
                    label = context.getString(R.string.nav_forward),
                    onClick = { callbacks.onForward() }
                )
            )
        }
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_bookmark,
                label = context.getString(R.string.nav_bookmark),
                badgeText = if (state.isBookmarked) context.getString(R.string.menu_status_saved) else null,
                badgeHighlighted = state.isBookmarked,
                enabled = state.isBrowsableWebPage,
                onClick = { callbacks.onToggleBookmark() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_read_later,
                label = context.getString(R.string.menu_save_offline),
                enabled = state.isBrowsableWebPage,
                onClick = { callbacks.onSaveReadLater() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_summarize,
                label = context.getString(R.string.nav_summarize),
                badgeText = context.getString(R.string.menu_status_credits, state.remainingAiCredits),
                badgeHighlighted = state.remainingAiCredits > 0,
                enabled = state.isBrowsableWebPage,
                onClick = { callbacks.onSummarizePage() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_reader,
                label = context.getString(R.string.reader_mode_title),
                enabled = state.isBrowsableWebPage,
                onClick = { callbacks.onOpenReaderMode() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_search,
                label = context.getString(R.string.find_in_page_title),
                enabled = state.isBrowsableWebPage,
                onClick = { callbacks.onFindInPage() }
            )
        )
        val shieldBadge = when {
            !state.isAdBlockEnabled -> offText
            state.isAdBlockPausedForSite -> context.getString(R.string.adblock_status_paused)
            else -> context.getString(R.string.adblock_blocked_badge, state.blockedAdsCount)
        }
        val shieldActive = state.isAdBlockEnabled && !state.isAdBlockPausedForSite
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_shield,
                label = context.getString(R.string.menu_adblock_shield),
                badgeText = shieldBadge,
                badgeHighlighted = shieldActive,
                enabled = state.isBrowsableWebPage && state.isAdBlockEnabled,
                onClick = { callbacks.onToggleAdBlockForSite() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_qr,
                label = context.getString(R.string.menu_share_qr),
                enabled = state.isBrowsableWebPage,
                onClick = { callbacks.onShareQr() }
            )
        )

        // Section 2: View & Input Controls
        addSectionHeader(context.getString(R.string.menu_section_view))
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_mouse,
                label = context.getString(R.string.mode_virtual_mouse),
                badgeText = if (state.isVirtualMouseEnabled) onText else offText,
                badgeHighlighted = state.isVirtualMouseEnabled,
                onClick = { callbacks.onToggleVirtualMouse() }
            )
        )
        val desktopBadge = (if (state.isDesktopMode) onText else offText) +
            if (state.isSiteDesktopSaved) " ★" else ""
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_desktop,
                label = context.getString(R.string.nav_desktop_mode),
                badgeText = desktopBadge,
                badgeHighlighted = state.isDesktopMode || state.isSiteDesktopSaved,
                onClick = { callbacks.onToggleDesktopMode() }
            )
        )
        val zoomBadge = "${state.textZoomPercent}%" + if (state.isSiteZoomSaved) " ★" else ""
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_zoom,
                label = context.getString(R.string.menu_text_zoom),
                badgeText = zoomBadge,
                badgeHighlighted = state.textZoomPercent != 100 || state.isSiteZoomSaved,
                enabled = state.isBrowsableWebPage,
                keepMenuOpen = true,
                onClick = { callbacks.onCycleTextZoom() }
            )
        )
        if (state.isBrowsableWebPage && state.hasSiteViewOverride) {
            addActionRow(
                MenuActionItem(
                    iconRes = R.drawable.ic_nav_restore,
                    label = context.getString(R.string.site_view_reset_action),
                    onClick = { callbacks.onResetSiteView() }
                )
            )
        }
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_timer,
                label = context.getString(R.string.sleep_timer_title),
                badgeText = state.sleepTimerBadge ?: offText,
                badgeHighlighted = state.sleepTimerBadge != null,
                onClick = { callbacks.onOpenSleepTimer() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = if (state.isFullscreen) R.drawable.ic_nav_fullscreen_exit else R.drawable.ic_nav_fullscreen,
                label = context.getString(R.string.nav_fullscreen),
                badgeText = if (state.isFullscreen) onText else offText,
                badgeHighlighted = state.isFullscreen,
                onClick = { callbacks.onToggleFullscreen() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_dark_mode,
                label = context.getString(R.string.nav_dark_mode),
                badgeText = if (state.isForceDarkMode) onText else offText,
                badgeHighlighted = state.isForceDarkMode,
                onClick = { callbacks.onToggleDarkMode() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_gamepad,
                label = context.getString(R.string.nav_game_mode),
                badgeText = if (state.isGameModeActive) onText else offText,
                badgeHighlighted = state.isGameModeActive,
                onClick = { callbacks.onToggleGameMode() }
            )
        )

        // Section 3: Library & App
        addSectionHeader(context.getString(R.string.menu_section_library))
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_bookmarks_list,
                label = context.getString(R.string.bookmarks),
                onClick = { callbacks.onOpenBookmarks() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_read_later,
                label = context.getString(R.string.read_later_title),
                onClick = { callbacks.onOpenReadLater() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_download,
                label = context.getString(R.string.downloads_title),
                badgeText = if (state.activeDownloadsCount > 0) "${state.activeDownloadsCount}" else null,
                badgeHighlighted = state.activeDownloadsCount > 0,
                onClick = { callbacks.onOpenDownloads() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_history,
                label = context.getString(R.string.history),
                onClick = { callbacks.onOpenHistory() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_search,
                label = context.getString(R.string.settings_search_engine_title),
                badgeText = state.searchEngineName,
                badgeHighlighted = true,
                onClick = { callbacks.onChooseSearchEngine() }
            )
        )
        addActionRow(
            MenuActionItem(
                iconRes = R.drawable.ic_nav_settings,
                label = context.getString(R.string.settings),
                onClick = { callbacks.onOpenSettings() }
            )
        )
    }

    private fun addSectionHeader(title: String) {
        val tv = TextView(context).apply {
            text = title.uppercase()
            textSize = 11f
            setTextColor(ThemeHelper.getTextSecondaryColor(context))
            setPadding(
                (6 * resources.displayMetrics.density).toInt(),
                (10 * resources.displayMetrics.density).toInt(),
                0,
                (6 * resources.displayMetrics.density).toInt()
            )
            letterSpacing = 0.08f
            isFocusable = false
        }
        itemsContainer.addView(tv)
    }

    private fun addActionRow(item: MenuActionItem) {
        val row = LayoutInflater.from(context).inflate(R.layout.item_quick_menu_row, itemsContainer, false)
        val ivIcon = row.findViewById<ImageView>(R.id.ivMenuRowIcon)
        val tvLabel = row.findViewById<TextView>(R.id.tvMenuRowLabel)
        val tvBadge = row.findViewById<TextView>(R.id.tvMenuRowBadge)

        val textPrimary = ThemeHelper.getTextPrimaryColor(context)
        val textSecondary = ThemeHelper.getTextSecondaryColor(context)
        val accent = ThemeHelper.getAccentColor(context)

        row.setBackgroundResource(ThemeHelper.getFocusableItemBackground(context))
        row.isEnabled = item.enabled
        row.isFocusable = item.enabled
        row.alpha = if (item.enabled) 1f else 0.42f

        ivIcon.setImageResource(item.iconRes)
        ivIcon.imageTintList = ColorStateList.valueOf(if (item.badgeHighlighted) accent else textPrimary)

        tvLabel.text = item.label
        tvLabel.setTextColor(textPrimary)

        if (!item.badgeText.isNullOrBlank()) {
            tvBadge.visibility = View.VISIBLE
            tvBadge.text = item.badgeText
            tvBadge.setBackgroundResource(ThemeHelper.getStepBadgeBackground(context))
            tvBadge.setTextColor(if (item.badgeHighlighted) accent else textSecondary)
        } else {
            tvBadge.visibility = View.GONE
        }

        if (item.enabled) {
            FocusAnimationHelper.apply(row)
            row.setOnClickListener {
                if (item.keepMenuOpen) {
                    item.onClick()
                } else {
                    hide(invokeDismissCallback = false)
                    item.onClick()
                }
            }
        }

        itemsContainer.addView(row)
    }

    private fun focusFirstEnabledRow() {
        for (i in 0 until itemsContainer.childCount) {
            val child = itemsContainer.getChildAt(i)
            if (child.isFocusable && child.isEnabled) {
                child.requestFocus()
                return
            }
        }
        btnClose.requestFocus()
    }
}
