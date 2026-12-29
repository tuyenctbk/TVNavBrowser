package com.tdpham.navitvbrowser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import com.tdpham.navitvbrowser.R

/**
 * Pure-Kotlin formatting helper for the Find in Page match indicator.
 */
object FindInPageFormatter {
    fun formatMatchCount(query: String, activeMatchOrdinal: Int, numberOfMatches: Int): String {
        if (query.isBlank()) return ""
        if (numberOfMatches <= 0) return "0/0"
        val displayIndex = (activeMatchOrdinal + 1).coerceIn(1, numberOfMatches)
        return "$displayIndex/$numberOfMatches"
    }
}

/**
 * Self-contained controller for the TV-friendly Find in Page search bar.
 */
class FindInPageController(
    private val context: Context,
    private val container: View,
    private val webViewProvider: () -> WebView?,
    private val onDismissed: () -> Unit
) {

    private val ivIcon: ImageView = container.findViewById(R.id.ivFindIcon)
    private val etQuery: EditText = container.findViewById(R.id.etFindQuery)
    private val tvCount: TextView = container.findViewById(R.id.tvFindCount)
    private val btnPrev: ImageButton = container.findViewById(R.id.btnFindPrev)
    private val btnNext: ImageButton = container.findViewById(R.id.btnFindNext)
    private val btnClose: ImageButton = container.findViewById(R.id.btnFindClose)

    private var boundWebView: WebView? = null
    private var currentQuery: String = ""
    private var suppressTextWatcher: Boolean = false

    val isVisible: Boolean
        get() = container.visibility == View.VISIBLE

    init {
        FocusAnimationHelper.applyAll(btnPrev, btnNext, btnClose)
        updateNavButtons(enabled = false)

        etQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isVisible && !suppressTextWatcher) {
                    runSearch(s?.toString().orEmpty())
                }
            }
        })

        etQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                val text = etQuery.text?.toString().orEmpty()
                if (text.isNotBlank()) {
                    if (text != currentQuery) {
                        runSearch(text)
                    } else {
                        findNext(forward = true)
                    }
                }
                true
            } else {
                false
            }
        }

        btnPrev.setOnClickListener { findNext(forward = false) }
        btnNext.setOnClickListener { findNext(forward = true) }
        btnClose.setOnClickListener { hide() }
        applyTheme()
    }

    fun show(initialQuery: String = "") {
        applyTheme()
        container.animate().cancel()
        val slideOffset = -12f * context.resources.displayMetrics.density
        container.alpha = 0f
        container.translationY = slideOffset
        container.visibility = View.VISIBLE
        container.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(170L)
            .start()
        if (initialQuery.isNotBlank()) {
            suppressTextWatcher = true
            etQuery.setText(initialQuery)
            etQuery.setSelection(initialQuery.length)
            suppressTextWatcher = false
            runSearch(initialQuery)
        } else if (etQuery.text?.isNotBlank() == true) {
            suppressTextWatcher = true
            etQuery.text?.clear()
            suppressTextWatcher = false
            tvCount.text = ""
            updateNavButtons(enabled = false)
        } else if (currentQuery.isNotBlank()) {
            runSearch(currentQuery)
        } else {
            tvCount.text = ""
            updateNavButtons(enabled = false)
        }
        etQuery.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(etQuery, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hide(invokeDismissCallback: Boolean = true) {
        if (!isVisible) return
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etQuery.windowToken, 0)
        clearMatches()
        container.animate().cancel()
        val slideOffset = -10f * context.resources.displayMetrics.density
        container.animate()
            .alpha(0f)
            .translationY(slideOffset)
            .setDuration(130L)
            .withEndAction {
                container.visibility = View.GONE
                container.alpha = 1f
                container.translationY = 0f
                if (invokeDismissCallback) {
                    onDismissed()
                }
            }
            .start()
    }

    fun cancelAnimations() {
        container.animate().cancel()
    }

    fun rebindToActiveWebView() {
        val active = webViewProvider()
        if (boundWebView !== active) {
            boundWebView?.setFindListener(null)
            boundWebView = active
        }
        if (isVisible && currentQuery.isNotBlank()) {
            runSearch(currentQuery)
        }
    }

    fun findNext(forward: Boolean) {
        val wv = webViewProvider() ?: return
        if (currentQuery.isBlank()) return
        wv.findNext(forward)
    }

    fun applyTheme() {
        val textPrimary = ThemeHelper.getTextPrimaryColor(context)
        val textSecondary = ThemeHelper.getTextSecondaryColor(context)
        val btnBg = ThemeHelper.getToolbarButtonBackground(context)
        val iconTint = ColorStateList.valueOf(textPrimary)

        container.setBackgroundResource(ThemeHelper.getOverlayCardBackground(context))
        ivIcon.imageTintList = ColorStateList.valueOf(ThemeHelper.getAccentColor(context))
        etQuery.setBackgroundResource(ThemeHelper.getUrlBarBackground(context))
        etQuery.setTextColor(textPrimary)
        etQuery.setHintTextColor(textSecondary)
        tvCount.setTextColor(textSecondary)
        listOf(btnPrev, btnNext, btnClose).forEach {
            it.setBackgroundResource(btnBg)
            it.imageTintList = iconTint
        }
    }

    private fun runSearch(rawQuery: String) {
        currentQuery = rawQuery.trim()
        val wv = webViewProvider() ?: return
        if (boundWebView !== wv) {
            boundWebView?.setFindListener(null)
            boundWebView = wv
        }
        if (currentQuery.isEmpty()) {
            wv.clearMatches()
            tvCount.text = ""
            updateNavButtons(enabled = false)
            return
        }
        wv.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            tvCount.text = FindInPageFormatter.formatMatchCount(
                currentQuery,
                activeMatchOrdinal,
                numberOfMatches
            )
            updateNavButtons(enabled = numberOfMatches > 0)
        }
        wv.findAllAsync(currentQuery)
    }

    private fun clearMatches() {
        runCatching { boundWebView?.clearMatches() }
        runCatching { boundWebView?.setFindListener(null) }
        boundWebView = null
        currentQuery = ""
        suppressTextWatcher = true
        etQuery.text?.clear()
        suppressTextWatcher = false
        tvCount.text = ""
        updateNavButtons(enabled = false)
    }

    private fun updateNavButtons(enabled: Boolean) {
        btnPrev.isEnabled = enabled
        btnNext.isEnabled = enabled
        btnPrev.alpha = if (enabled) 1f else 0.4f
        btnNext.alpha = if (enabled) 1f else 0.4f
    }
}
