package com.tdpham.navitvbrowser

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tdpham.navitvbrowser.ui.FocusAnimationHelper
import com.tdpham.navitvbrowser.ui.ThemeHelper
import com.tdpham.navitvbrowser.ui.applySmoothOpenTransition
import com.tdpham.navitvbrowser.ui.dismissSafely
import com.tdpham.navitvbrowser.ui.finishSafely
import com.tdpham.navitvbrowser.data.db.BrowserDatabase
import com.tdpham.navitvbrowser.data.entity.BookmarkEntity
import com.tdpham.navitvbrowser.data.repository.BookmarkRepository
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import com.tdpham.navitvbrowser.util.FirebaseInitializer
import com.tdpham.navitvbrowser.util.ListFilterHelper
import com.tdpham.navitvbrowser.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BookmarksActivity : ComponentActivity() {

    private lateinit var container: LinearLayout
    private lateinit var emptyView: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnClearSearch: ImageButton
    private lateinit var repository: BookmarkRepository
    private var allBookmarks: List<BookmarkEntity> = emptyList()
    private var currentQuery: String = ""
    private var hasRenderedOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_bookmarks)
        applySmoothOpenTransition()

        ThemeHelper.applyActivityThemeView(this, findViewById(android.R.id.content))

        FirebaseInitializer.logEvent("bookmarks_screen_opened")

        container = findViewById(R.id.bookmarksContainer)
        emptyView = findViewById(R.id.tvEmpty)
        etSearch = findViewById(R.id.etBookmarksSearch)
        btnClearSearch = findViewById(R.id.btnClearBookmarksSearch)
        val btnBookmarksBack: ImageButton = findViewById(R.id.btnBookmarksBack)
        val btnSyncBookmarks: android.widget.Button = findViewById(R.id.btnSyncBookmarks)
        val db = BrowserDatabase.getInstance(applicationContext)
        repository = BookmarkRepository(db.bookmarkDao())

        val textPrimary = ThemeHelper.getTextPrimaryColor(this)
        val textSecondary = ThemeHelper.getTextSecondaryColor(this)
        btnBookmarksBack.setBackgroundResource(ThemeHelper.getToolbarButtonBackground(this))
        btnBookmarksBack.imageTintList = android.content.res.ColorStateList.valueOf(textPrimary)
        etSearch.setBackgroundResource(ThemeHelper.getUrlBarBackground(this))
        etSearch.setTextColor(textPrimary)
        etSearch.setHintTextColor(textSecondary)
        btnClearSearch.setBackgroundResource(ThemeHelper.getToolbarButtonBackground(this))
        btnClearSearch.imageTintList = android.content.res.ColorStateList.valueOf(textPrimary)
        FocusAnimationHelper.applyAll(btnBookmarksBack, btnClearSearch, btnSyncBookmarks)
        btnBookmarksBack.setOnClickListener { finishSafely() }

        btnClearSearch.setOnClickListener {
            etSearch.setText("")
            etSearch.requestFocus()
        }
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString().orEmpty()
                btnClearSearch.visibility = if (currentQuery.isNotEmpty()) View.VISIBLE else View.GONE
                applyFilterAndRender()
            }
        })
        btnSyncBookmarks.setOnClickListener {
            android.widget.Toast.makeText(this, R.string.sync_bookmarks_syncing, android.widget.Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = com.tdpham.navitvbrowser.data.sync.BookmarkSyncManager.syncBookmarks(
                    applicationContext,
                    repository,
                    forceManual = true
                )
                if (isFinishing || isDestroyed) return@launch
                result.onSuccess { count ->
                    android.widget.Toast.makeText(applicationContext, getString(R.string.sync_bookmarks_success, count), android.widget.Toast.LENGTH_LONG).show()
                }.onFailure {
                    android.widget.Toast.makeText(applicationContext, R.string.sync_bookmarks_error, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }

        lifecycleScope.launch {
            // Auto-sync from cloud on launch if enabled
            com.tdpham.navitvbrowser.data.sync.BookmarkSyncManager.syncBookmarks(applicationContext, repository)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.getAllBookmarks().collectLatest { list ->
                    allBookmarks = list
                    applyFilterAndRender()
                }
            }
        }
    }

    private fun applyFilterAndRender() {
        val filtered = ListFilterHelper.filterItems(
            items = allBookmarks,
            rawQuery = currentQuery,
            titleSelector = { it.title },
            urlSelector = { it.url }
        )
        renderBookmarks(filtered)
    }

    private fun renderBookmarks(list: List<BookmarkEntity>) {
        val focusedIndex = (0 until container.childCount).firstOrNull { i ->
            val child = container.getChildAt(i)
            child.hasFocus() || child.findFocus() != null
        } ?: -1
        val hadRowFocus = focusedIndex >= 0

        container.removeAllViews()
        emptyView.visibility = if (list.isEmpty()) TextView.VISIBLE else TextView.GONE
        emptyView.setText(
            if (currentQuery.isNotBlank() && allBookmarks.isNotEmpty()) {
                R.string.search_no_matches
            } else {
                R.string.bookmarks_empty
            }
        )

        val inflater = LayoutInflater.from(this)
        val accentTint = android.content.res.ColorStateList.valueOf(ThemeHelper.getAccentColor(this))
        val textPrimary = ThemeHelper.getTextPrimaryColor(this)
        val textSecondary = ThemeHelper.getTextSecondaryColor(this)
        val secondaryTint = android.content.res.ColorStateList.valueOf(textSecondary)
        val itemBg = ThemeHelper.getFocusableItemBackground(this)
        val btnBg = ThemeHelper.getToolbarButtonBackground(this)
        list.forEachIndexed { index, bookmark ->
            val row = inflater.inflate(R.layout.item_url_row, container, false)
            val rowContent = row.findViewById<android.view.View>(R.id.rowContent)
            val ivRowIcon = row.findViewById<ImageView>(R.id.ivRowIcon)
            val tvRowTitle = row.findViewById<TextView>(R.id.tvRowTitle)
            val tvRowUrl = row.findViewById<TextView>(R.id.tvRowUrl)
            val btnDeleteRow = row.findViewById<ImageButton>(R.id.btnDeleteRow)

            ivRowIcon.setImageResource(R.drawable.ic_nav_bookmark)
            ivRowIcon.imageTintList = accentTint
            tvRowTitle.text = bookmark.title
            tvRowTitle.setTextColor(textPrimary)
            tvRowUrl.text = bookmark.url
            tvRowUrl.setTextColor(textSecondary)
            rowContent.setBackgroundResource(itemBg)
            btnDeleteRow.setBackgroundResource(btnBg)
            btnDeleteRow.imageTintList = secondaryTint

            FocusAnimationHelper.apply(rowContent)
            FocusAnimationHelper.apply(btnDeleteRow)
            if (!hasRenderedOnce) {
                FocusAnimationHelper.animateEntrance(row, index)
            }

            rowContent.setOnClickListener {
                FirebaseInitializer.logEvent("bookmark_opened", mapOf("host" to UrlUtils.hostOf(bookmark.url)))
                openUrl(bookmark.url)
            }
            rowContent.setOnLongClickListener {
                confirmDeleteBookmark(bookmark)
                true
            }
            btnDeleteRow.setOnClickListener {
                confirmDeleteBookmark(bookmark)
            }
            container.addView(row)
        }
        hasRenderedOnce = true

        if (hadRowFocus) {
            if (container.childCount > 0) {
                val targetIdx = focusedIndex.coerceIn(0, container.childCount - 1)
                container.getChildAt(targetIdx)?.findViewById<android.view.View>(R.id.rowContent)?.requestFocus()
            } else {
                findViewById<android.view.View>(R.id.btnBookmarksBack)?.requestFocus()
            }
        }
    }

    private fun confirmDeleteBookmark(bookmark: BookmarkEntity) {
        AlertDialog.Builder(this, ThemeHelper.getDialogTheme(this))
            .setTitle(R.string.bookmarks)
            .setMessage(getString(R.string.url_row_format, bookmark.title, bookmark.url))
            .setPositiveButton(R.string.action_delete) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely()
                FirebaseInitializer.logEvent("bookmark_deleted", mapOf("host" to UrlUtils.hostOf(bookmark.url)))
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        repository.removeBookmark(bookmark)
                        com.tdpham.navitvbrowser.data.sync.BookmarkSyncManager.deleteBookmark(applicationContext, bookmark)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely()
            }
            .show()
    }

    private fun openUrl(url: String) {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_URL, url)
            }
        )
        finishSafely()
    }
}
