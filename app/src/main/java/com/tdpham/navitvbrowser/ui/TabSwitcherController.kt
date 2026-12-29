package com.tdpham.navitvbrowser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.tdpham.navitvbrowser.R
import com.tdpham.navitvbrowser.browser.BrowserTabSummary

/**
 * Self-contained controller for the TV-first & touch-friendly Quick Tab Switcher overlay.
 */
class TabSwitcherController(
    private val context: Context,
    private val overlay: FrameLayout,
    private val onSelectTab: (tabId: String) -> Unit,
    private val onCloseTab: (tabId: String) -> Unit,
    private val onNewTab: () -> Unit,
    private val onReopenClosedTab: () -> Unit,
    private val onCloseOtherTabs: () -> Unit,
    private val onDismissed: () -> Unit
) {

    private val card: View = overlay.findViewById(R.id.tabSwitcherCard)
    private val tvTitle: TextView = overlay.findViewById(R.id.tvTabSwitcherTitle)
    private val btnNewTab: Button = overlay.findViewById(R.id.btnNewTab)
    private val btnReopenClosed: Button = overlay.findViewById(R.id.btnReopenClosedTab)
    private val btnCloseOthers: Button = overlay.findViewById(R.id.btnCloseOtherTabs)
    private val btnCloseOverlay: ImageButton = overlay.findViewById(R.id.btnCloseTabSwitcher)
    private val tabCardsContainer: LinearLayout = overlay.findViewById(R.id.tabCardsContainer)

    private var latestTabs: List<BrowserTabSummary> = emptyList()
    private var maxTabs: Int = 6
    private var latestClosedTabCount: Int = 0
    var onVisibilityChanged: (() -> Unit)? = null

    val isVisible: Boolean
        get() = overlay.visibility == View.VISIBLE

    init {
        FocusAnimationHelper.applyAll(btnNewTab, btnReopenClosed, btnCloseOthers, btnCloseOverlay)

        // Tap outside the card to dismiss cleanly on touch devices
        overlay.setOnClickListener { hide() }
        card.setOnClickListener { /* consume click inside card */ }

        btnNewTab.setOnClickListener {
            onNewTab()
        }
        btnReopenClosed.setOnClickListener {
            onReopenClosedTab()
        }
        btnCloseOthers.setOnClickListener {
            onCloseOtherTabs()
        }
        btnCloseOverlay.setOnClickListener {
            hide()
        }
    }

    fun show(tabs: List<BrowserTabSummary>, maxTabLimit: Int, closedTabCount: Int = 0) {
        latestTabs = tabs
        maxTabs = maxTabLimit
        latestClosedTabCount = closedTabCount
        renderTabs(tabs, maxTabLimit)
        applyTheme()

        overlay.visibility = View.VISIBLE
        onVisibilityChanged?.invoke()
        card.animate().cancel()
        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(170L)
            .start()

        focusActiveCardOrNewTab()
    }

    fun updateIfVisible(tabs: List<BrowserTabSummary>, maxTabLimit: Int, closedTabCount: Int = latestClosedTabCount) {
        val hadFocus = overlay.hasFocus()
        val focusedTabId = (tabCardsContainer.focusedChild?.tag as? String)
            ?: run {
                var id: String? = null
                for (i in 0 until tabCardsContainer.childCount) {
                    val child = tabCardsContainer.getChildAt(i)
                    if (child.hasFocus()) {
                        id = child.tag as? String
                        break
                    }
                }
                id
            }
        val focusedChildIdx = if (focusedTabId != null) {
            latestTabs.indexOfFirst { it.id == focusedTabId }
        } else -1
        val focusedHeaderId = overlay.findFocus()?.id ?: View.NO_ID
        val focusedCloseOnCard = focusedHeaderId == R.id.btnCloseTabCard

        latestTabs = tabs
        maxTabs = maxTabLimit
        latestClosedTabCount = closedTabCount
        if (!isVisible) return
        renderTabs(tabs, maxTabLimit)
        if (!hadFocus) return

        when {
            focusedTabId != null -> {
                var restored = false
                for (i in 0 until tabCardsContainer.childCount) {
                    val child = tabCardsContainer.getChildAt(i)
                    if (child.tag == focusedTabId) {
                        if (focusedCloseOnCard) {
                            child.findViewById<View>(R.id.btnCloseTabCard)?.requestFocus()
                        } else {
                            child.requestFocus()
                        }
                        restored = true
                        break
                    }
                }
                if (!restored) {
                    if (tabCardsContainer.childCount > 0 && focusedChildIdx >= 0) {
                        val neighbor = tabCardsContainer.getChildAt(
                            focusedChildIdx.coerceIn(0, tabCardsContainer.childCount - 1)
                        )
                        neighbor.requestFocus()
                    } else {
                        focusActiveCardOrNewTab()
                    }
                }
            }
            focusedHeaderId == R.id.btnNewTab && btnNewTab.isEnabled -> btnNewTab.requestFocus()
            focusedHeaderId == R.id.btnReopenClosedTab && btnReopenClosed.visibility == View.VISIBLE ->
                btnReopenClosed.requestFocus()
            focusedHeaderId == R.id.btnCloseOtherTabs && btnCloseOthers.visibility == View.VISIBLE ->
                btnCloseOthers.requestFocus()
            focusedHeaderId == R.id.btnCloseTabSwitcher -> btnCloseOverlay.requestFocus()
            else -> focusActiveCardOrNewTab()
        }
    }

    fun hide(invokeDismissCallback: Boolean = true) {
        if (overlay.visibility != View.VISIBLE) return
        card.animate().cancel()
        card.animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(130L)
            .withEndAction {
                overlay.visibility = View.GONE
                card.alpha = 1f
                card.scaleX = 1f
                card.scaleY = 1f
                onVisibilityChanged?.invoke()
                if (invokeDismissCallback) onDismissed()
            }
            .start()
    }

    fun cancelAnimations() {
        card.animate().cancel()
    }

    fun applyTheme() {
        val btnBg = ThemeHelper.getToolbarButtonBackground(context)
        val textPrimary = ThemeHelper.getTextPrimaryColor(context)
        val accent = ThemeHelper.getAccentColor(context)

        card.setBackgroundResource(ThemeHelper.getOverlayCardBackground(context))
        tvTitle.setTextColor(accent)

        listOf(btnNewTab, btnReopenClosed, btnCloseOthers).forEach { btn ->
            btn.setBackgroundResource(btnBg)
            btn.setTextColor(textPrimary)
            btn.compoundDrawablesRelative.filterNotNull().forEach { d ->
                d.mutate().setTint(accent)
            }
        }
        btnCloseOverlay.setBackgroundResource(btnBg)
        btnCloseOverlay.imageTintList = ColorStateList.valueOf(textPrimary)

        if (isVisible && latestTabs.isNotEmpty()) {
            renderTabs(latestTabs, maxTabs)
        }
    }

    private fun renderTabs(tabs: List<BrowserTabSummary>, maxTabLimit: Int) {
        tvTitle.text = context.getString(R.string.tabs_title, tabs.size, maxTabLimit)
        btnCloseOthers.visibility = if (tabs.size > 1) View.VISIBLE else View.GONE
        btnReopenClosed.visibility = if (latestClosedTabCount > 0) View.VISIBLE else View.GONE
        btnNewTab.isEnabled = tabs.size < maxTabLimit
        btnNewTab.alpha = if (tabs.size < maxTabLimit) 1f else 0.45f

        tabCardsContainer.removeAllViews()
        val inflater = LayoutInflater.from(context)
        val itemBg = ThemeHelper.getFocusableItemBackground(context)
        val btnBg = ThemeHelper.getToolbarButtonBackground(context)
        val badgeBg = ThemeHelper.getStepBadgeBackground(context)
        val textPrimary = ThemeHelper.getTextPrimaryColor(context)
        val textSecondary = ThemeHelper.getTextSecondaryColor(context)
        val accent = ThemeHelper.getAccentColor(context)

        tabs.forEach { tab ->
            val cardView = inflater.inflate(R.layout.item_tab_card, tabCardsContainer, false)
            val tvBadge = cardView.findViewById<TextView>(R.id.tvTabActiveBadge)
            val tvTabTitle = cardView.findViewById<TextView>(R.id.tvTabTitle)
            val tvTabHost = cardView.findViewById<TextView>(R.id.tvTabHost)
            val btnClose = cardView.findViewById<ImageButton>(R.id.btnCloseTabCard)

            cardView.setBackgroundResource(itemBg)
            cardView.tag = tab.id

            tvBadge.visibility = if (tab.isActive) View.VISIBLE else View.GONE
            tvBadge.setBackgroundResource(badgeBg)
            tvBadge.setTextColor(accent)

            tvTabTitle.text = tab.title
            tvTabTitle.setTextColor(if (tab.isActive) accent else textPrimary)

            tvTabHost.text = tab.hostLabel
            tvTabHost.setTextColor(textSecondary)

            btnClose.setBackgroundResource(btnBg)
            btnClose.imageTintList = ColorStateList.valueOf(textPrimary)
            FocusAnimationHelper.applyAll(cardView, btnClose)

            cardView.setOnClickListener {
                hide(invokeDismissCallback = false)
                onSelectTab(tab.id)
            }
            cardView.setOnLongClickListener {
                onCloseTab(tab.id)
                true
            }
            btnClose.setOnClickListener {
                onCloseTab(tab.id)
            }

            tabCardsContainer.addView(cardView)
        }
    }

    private fun focusActiveCardOrNewTab() {
        var focused = false
        for (i in 0 until tabCardsContainer.childCount) {
            val child = tabCardsContainer.getChildAt(i)
            val badge = child.findViewById<View>(R.id.tvTabActiveBadge)
            if (badge?.visibility == View.VISIBLE) {
                child.requestFocus()
                focused = true
                break
            }
        }
        if (!focused) {
            if (tabCardsContainer.childCount > 0) {
                tabCardsContainer.getChildAt(0).requestFocus()
            } else {
                btnNewTab.requestFocus()
            }
        }
    }
}
