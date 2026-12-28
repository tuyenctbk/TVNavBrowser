package com.tdpham.navitvbrowser

import android.content.Intent
import android.os.Bundle
import android.text.Html
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.tdpham.navitvbrowser.data.db.BrowserDatabase
import com.tdpham.navitvbrowser.data.entity.ReadLaterEntity
import com.tdpham.navitvbrowser.data.repository.ReadLaterRepository
import com.tdpham.navitvbrowser.ui.FocusAnimationHelper
import com.tdpham.navitvbrowser.ui.ThemeHelper
import com.tdpham.navitvbrowser.ui.applySmoothOpenTransition
import com.tdpham.navitvbrowser.ui.finishSafely
import com.tdpham.navitvbrowser.util.FirebaseInitializer
import com.tdpham.navitvbrowser.util.ShareHelper
import com.tdpham.navitvbrowser.util.TtsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReadLaterReaderActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ARTICLE_ID = "extra_article_id"
    }

    private lateinit var repository: ReadLaterRepository
    private var currentArticle: ReadLaterEntity? = null
    private var ttsHelper: TtsHelper? = null

    private lateinit var tvArticleTitle: TextView
    private lateinit var tvArticleUrl: TextView
    private lateinit var tvArticleContent: TextView
    private lateinit var btnSpeakArticle: Button
    private lateinit var btnQrArticle: Button
    private lateinit var btnToggleReadStatus: Button
    private lateinit var btnOpenOnline: Button
    private lateinit var btnReaderBack: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_read_later_reader)
        applySmoothOpenTransition()

        ThemeHelper.applyActivityThemeView(this, findViewById(android.R.id.content))

        FirebaseInitializer.logEvent("read_later_reader_opened")

        val db = BrowserDatabase.getInstance(applicationContext)
        repository = ReadLaterRepository(db.readLaterDao())

        tvArticleTitle = findViewById(R.id.tvArticleTitle)
        tvArticleUrl = findViewById(R.id.tvArticleUrl)
        tvArticleContent = findViewById(R.id.tvArticleContent)
        btnSpeakArticle = findViewById(R.id.btnSpeakArticle)
        btnQrArticle = findViewById(R.id.btnQrArticle)
        btnToggleReadStatus = findViewById(R.id.btnToggleReadStatus)
        btnOpenOnline = findViewById(R.id.btnOpenOnline)
        btnReaderBack = findViewById(R.id.btnReaderBack)

        val btnBg = ThemeHelper.getToolbarButtonBackground(this)
        val textPrimary = ThemeHelper.getTextPrimaryColor(this)
        val textSecondary = ThemeHelper.getTextSecondaryColor(this)
        tvArticleTitle.setTextColor(textPrimary)
        tvArticleUrl.setTextColor(textSecondary)
        tvArticleContent.setTextColor(textPrimary)
        btnReaderBack.setBackgroundResource(btnBg)
        btnReaderBack.imageTintList = android.content.res.ColorStateList.valueOf(textPrimary)
        btnSpeakArticle.setBackgroundResource(btnBg)
        btnSpeakArticle.setTextColor(textPrimary)
        btnQrArticle.setBackgroundResource(btnBg)
        btnQrArticle.setTextColor(textPrimary)
        btnOpenOnline.setBackgroundResource(btnBg)
        btnOpenOnline.setTextColor(textPrimary)
        btnToggleReadStatus.setBackgroundResource(btnBg)
        btnToggleReadStatus.setTextColor(textPrimary)

        FocusAnimationHelper.applyAll(
            btnReaderBack, btnSpeakArticle, btnQrArticle, btnOpenOnline, btnToggleReadStatus
        )

        ttsHelper = TtsHelper(this) { speaking ->
            btnSpeakArticle.text = getString(
                if (speaking) R.string.tts_stop_reading else R.string.tts_read_aloud
            )
        }

        btnReaderBack.setOnClickListener { finishSafely() }

        btnSpeakArticle.setOnClickListener {
            val title = tvArticleTitle.text?.toString().orEmpty()
            val body = tvArticleContent.text?.toString().orEmpty()
            val fullSpeech = if (title.isNotBlank()) "$title. $body" else body
            ttsHelper?.toggleSpeak(fullSpeech)
        }

        btnQrArticle.setOnClickListener {
            val article = currentArticle ?: return@setOnClickListener
            ShareHelper.showPageQrDialog(this, article.url, article.title)
        }

        val articleId = intent.getLongExtra(EXTRA_ARTICLE_ID, -1L)
        if (articleId == -1L) {
            Toast.makeText(this, R.string.read_later_empty, Toast.LENGTH_SHORT).show()
            finishSafely()
            return
        }

        lifecycleScope.launch {
            val article = withContext(Dispatchers.IO) { repository.getArticleById(articleId) }
            if (isFinishing || isDestroyed) return@launch
            if (article == null) {
                Toast.makeText(applicationContext, R.string.read_later_empty, Toast.LENGTH_SHORT).show()
                finishSafely()
                return@launch
            }
            val formattedText = withContext(Dispatchers.Default) {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                        Html.fromHtml(article.contentHtml, Html.FROM_HTML_MODE_COMPACT)
                    } else {
                        @Suppress("DEPRECATION")
                        Html.fromHtml(article.contentHtml)
                    }
                } catch (_: Exception) {
                    article.excerpt
                }
            }
            if (isFinishing || isDestroyed) return@launch

            currentArticle = if (article.isRead) article else article.copy(isRead = true)
            displayArticle(article, formattedText)

            // Mark as read automatically when opened
            if (!article.isRead) {
                withContext(Dispatchers.IO) { repository.markAsRead(article.id, true) }
            }
        }

        btnToggleReadStatus.setOnClickListener {
            val article = currentArticle ?: return@setOnClickListener
            val nextState = !article.isRead
            currentArticle = article.copy(isRead = nextState)
            updateReadButtonText(nextState)
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { repository.markAsRead(article.id, nextState) }
            }
        }

        btnOpenOnline.setOnClickListener {
            val url = currentArticle?.url ?: return@setOnClickListener
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_URL, url)
                }
            )
            finishSafely()
        }
    }

    private fun displayArticle(article: ReadLaterEntity, formattedText: CharSequence?) {
        tvArticleTitle.text = article.title
        tvArticleUrl.text = article.url
        tvArticleContent.text = if (formattedText.isNullOrBlank()) article.excerpt else formattedText
        updateReadButtonText(true)
    }

    private fun updateReadButtonText(isRead: Boolean) {
        btnToggleReadStatus.text = if (isRead) getString(R.string.read_later_mark_unread) else getString(R.string.read_later_mark_read)
    }

    override fun onStop() {
        ttsHelper?.stop()
        super.onStop()
    }

    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.fade_in, android.R.anim.fade_out)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    override fun onDestroy() {
        ttsHelper?.shutdown()
        ttsHelper = null
        super.onDestroy()
    }
}
