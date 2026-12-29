package com.tdpham.navitvbrowser.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.View
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import com.tdpham.navitvbrowser.R
import com.tdpham.navitvbrowser.util.UrlUtils
import org.json.JSONObject
import kotlin.math.ceil

/**
 * Pure-Kotlin helpers for Live Reader Mode text cleanup, reading time, and font sizing.
 */
object ReaderTextFormatter {
    const val MIN_FONT_SP = 14f
    const val MAX_FONT_SP = 32f
    const val DEFAULT_FONT_SP = 20f
    const val FONT_STEP_SP = 2f

    fun normalizeParagraphs(rawText: String): String {
        if (rawText.isBlank()) return ""
        return rawText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split(Regex("\n+"))
            .map { line -> line.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
    }

    fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        return text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
    }

    fun estimateReadingMinutes(text: String): Int {
        val words = countWords(text)
        if (words == 0) return 0
        return ceil(words / 200.0).toInt().coerceAtLeast(1)
    }

    fun clampFontSp(sizeSp: Float): Float = sizeSp.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
}

/**
 * Self-contained controller for Live Reader Mode on Android TV and touch devices.
 * Extracts clean article text from the active WebView into a high-contrast couch-readable overlay.
 */
class ReaderModeController(
    private val context: Context,
    private val overlay: FrameLayout,
    private val onSpeakToggle: (textToSpeak: String) -> Unit,
    private val onSaveOffline: () -> Unit,
    private val onDismissed: () -> Unit
) {
    private val card: View = overlay.findViewById(R.id.readerModeCard)
    private val tvBadge: TextView = overlay.findViewById(R.id.tvReaderBadge)
    private val btnFontDown: Button = overlay.findViewById(R.id.btnReaderFontDown)
    private val btnFontUp: Button = overlay.findViewById(R.id.btnReaderFontUp)
    private val btnSpeak: Button = overlay.findViewById(R.id.btnReaderSpeak)
    private val btnSaveOffline: Button = overlay.findViewById(R.id.btnReaderSaveOffline)
    private val btnClose: ImageButton = overlay.findViewById(R.id.btnCloseReader)
    private val scrollView: ScrollView = overlay.findViewById(R.id.readerScrollView)
    private val tvTitle: TextView = overlay.findViewById(R.id.tvReaderTitle)
    private val tvMeta: TextView = overlay.findViewById(R.id.tvReaderMeta)
    private val tvBody: TextView = overlay.findViewById(R.id.tvReaderBody)

    private var currentFontSp: Float = ReaderTextFormatter.DEFAULT_FONT_SP
    private var currentArticleText: String = ""
    private var extractionToken: Long = 0L
    var onVisibilityChanged: (() -> Unit)? = null

    val isVisible: Boolean
        get() = overlay.visibility == View.VISIBLE

    init {
        FocusAnimationHelper.applyAll(btnFontDown, btnFontUp, btnSpeak, btnSaveOffline, btnClose)
        overlay.setOnClickListener { hide() }
        card.setOnClickListener { /* consume inside click */ }
        btnClose.setOnClickListener { hide() }

        btnFontDown.setOnClickListener {
            currentFontSp = ReaderTextFormatter.clampFontSp(currentFontSp - ReaderTextFormatter.FONT_STEP_SP)
            applyFontSize()
        }
        btnFontUp.setOnClickListener {
            currentFontSp = ReaderTextFormatter.clampFontSp(currentFontSp + ReaderTextFormatter.FONT_STEP_SP)
            applyFontSize()
        }
        btnSpeak.setOnClickListener {
            if (currentArticleText.isNotBlank()) {
                onSpeakToggle(currentArticleText.take(4000))
            }
        }
        btnSaveOffline.setOnClickListener {
            onSaveOffline()
        }
        applyTheme()
        applyFontSize()
    }

    fun showFromWebView(webView: WebView, fallbackUrl: String, fallbackTitle: String) {
        applyTheme()
        applyFontSize()
        currentArticleText = ""
        tvTitle.text = fallbackTitle.ifBlank { context.getString(R.string.reader_mode_title) }
        tvMeta.text = UrlUtils.hostOf(fallbackUrl)
        tvBody.text = context.getString(R.string.reader_mode_loading)
        btnSpeak.isEnabled = false
        btnSpeak.alpha = 0.45f
        scrollView.scrollTo(0, 0)
        card.animate().cancel()
        overlay.animate().cancel()
        overlay.alpha = 0f
        card.scaleX = 0.96f
        card.scaleY = 0.96f
        overlay.visibility = View.VISIBLE
        onVisibilityChanged?.invoke()
        overlay.animate().alpha(1f).setDuration(180L).start()
        card.animate().scaleX(1f).scaleY(1f).setDuration(200L).start()
        btnClose.requestFocus()

        val js = """
            (function() {
              try {
                var root = document.querySelector('article') ||
                           document.querySelector('main') ||
                           document.querySelector('[role="main"]') ||
                           document.body;
                var nodes = root ? root.querySelectorAll('h1,h2,h3,p,li,blockquote') : [];
                var parts = [];
                var seen = new Set();
                for (var i = 0; i < nodes.length; i++) {
                  var el = nodes[i];
                  if (el.closest('nav,footer,header,aside,script,style,noscript,form')) continue;
                  var t = (el.innerText || '').trim();
                  if (t.length < 25 && el.tagName !== 'H1' && el.tagName !== 'H2' && el.tagName !== 'H3') continue;
                  if (seen.has(t)) continue;
                  seen.add(t);
                  parts.push(t);
                }
                var body = parts.join('\n\n');
                if (body.length < 80 && document.body) {
                  body = (document.body.innerText || '').trim();
                }
                return JSON.stringify({
                  title: document.title || '',
                  body: body.slice(0, 60000)
                });
              } catch (e) {
                return JSON.stringify({ title: document.title || '', body: '' });
              }
            })();
        """.trimIndent()

        val requestToken = ++extractionToken
        webView.evaluateJavascript(js) { raw ->
            val hostActivity = context as? Activity
            if (hostActivity != null && (hostActivity.isFinishing || hostActivity.isDestroyed)) {
                return@evaluateJavascript
            }
            if (requestToken != extractionToken || !isVisible) return@evaluateJavascript
            val parsed = parseExtractionResult(raw)
            val title = parsed.first.ifBlank { fallbackTitle }.ifBlank { context.getString(R.string.reader_mode_title) }
            val cleanedBody = ReaderTextFormatter.normalizeParagraphs(parsed.second)
            currentArticleText = cleanedBody
            tvTitle.text = title

            val host = UrlUtils.hostOf(fallbackUrl)
            val words = ReaderTextFormatter.countWords(cleanedBody)
            val minutes = ReaderTextFormatter.estimateReadingMinutes(cleanedBody)
            tvMeta.text = if (words > 0) {
                val readMeta = context.getString(R.string.ai_reading_time_format, minutes, words)
                if (host.isNotBlank()) "$host · $readMeta" else readMeta
            } else {
                host
            }

            tvBody.text = if (cleanedBody.isNotBlank()) {
                cleanedBody
            } else {
                context.getString(R.string.reader_mode_empty)
            }
            btnSpeak.isEnabled = cleanedBody.isNotBlank()
            btnSpeak.alpha = if (cleanedBody.isNotBlank()) 1f else 0.45f
            scrollView.scrollTo(0, 0)
        }
    }

    fun hide(invokeDismissCallback: Boolean = true) {
        if (!isVisible) return
        extractionToken++
        card.animate().cancel()
        overlay.animate().cancel()
        card.animate().scaleX(0.96f).scaleY(0.96f).setDuration(140L).start()
        overlay.animate().alpha(0f).setDuration(140L).withEndAction {
            overlay.visibility = View.GONE
            overlay.alpha = 1f
            card.scaleX = 1f
            card.scaleY = 1f
            onVisibilityChanged?.invoke()
            if (invokeDismissCallback) {
                onDismissed()
            }
        }.start()
    }

    fun cancelAnimations() {
        extractionToken++
        overlay.animate().cancel()
        card.animate().cancel()
    }

    fun applyTheme() {
        val textPrimary = ThemeHelper.getTextPrimaryColor(context)
        val textSecondary = ThemeHelper.getTextSecondaryColor(context)
        val accent = ThemeHelper.getAccentColor(context)
        val btnBg = ThemeHelper.getToolbarButtonBackground(context)

        card.setBackgroundResource(ThemeHelper.getOverlayCardBackground(context))
        tvBadge.setTextColor(accent)
        tvTitle.setTextColor(textPrimary)
        tvMeta.setTextColor(textSecondary)
        tvBody.setTextColor(textPrimary)

        listOf(btnFontDown, btnFontUp, btnSpeak, btnSaveOffline).forEach { btn ->
            btn.setBackgroundResource(btnBg)
            btn.setTextColor(textPrimary)
        }
        btnClose.setBackgroundResource(btnBg)
        btnClose.imageTintList = ColorStateList.valueOf(textPrimary)
    }

    private fun applyFontSize() {
        tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, currentFontSp)
        btnFontDown.isEnabled = currentFontSp > ReaderTextFormatter.MIN_FONT_SP
        btnFontUp.isEnabled = currentFontSp < ReaderTextFormatter.MAX_FONT_SP
        btnFontDown.alpha = if (btnFontDown.isEnabled) 1f else 0.45f
        btnFontUp.alpha = if (btnFontUp.isEnabled) 1f else 0.45f
    }

    private fun parseExtractionResult(raw: String?): Pair<String, String> {
        if (raw.isNullOrBlank() || raw == "null") return "" to ""
        return runCatching {
            val unquoted = JSONObject("{\"v\":$raw}").getString("v")
            val obj = JSONObject(unquoted)
            obj.optString("title") to obj.optString("body")
        }.getOrDefault("" to "")
    }
}
