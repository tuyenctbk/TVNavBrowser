package com.tdpham.navitvbrowser

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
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
import com.tdpham.navitvbrowser.util.DownloadFormatHelper
import com.tdpham.navitvbrowser.util.DownloadTracker
import com.tdpham.navitvbrowser.util.FirebaseInitializer
import com.tdpham.navitvbrowser.util.TrackedDownload
import com.tdpham.navitvbrowser.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-app Downloads manager tailored for Android TV remotes and touch devices.
 * Queries DownloadManager IDs tracked by [DownloadTracker] without broad storage permissions.
 */
class DownloadsActivity : ComponentActivity() {

    private data class DownloadRowState(
        val entry: TrackedDownload,
        val status: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val displayTitle: String,
        val mimeType: String
    ) {
        val isActive: Boolean
            get() = status == DownloadManager.STATUS_PENDING ||
                status == DownloadManager.STATUS_RUNNING ||
                status == DownloadManager.STATUS_PAUSED
    }

    private lateinit var container: LinearLayout
    private lateinit var emptyView: TextView
    private lateinit var btnClearAll: Button
    private lateinit var downloadManager: DownloadManager
    private var hasRenderedOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_downloads)
        applySmoothOpenTransition()

        ThemeHelper.applyActivityThemeView(this, findViewById(android.R.id.content))
        FirebaseInitializer.logEvent("downloads_screen_opened")

        downloadManager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        container = findViewById(R.id.downloadsContainer)
        emptyView = findViewById(R.id.tvDownloadsEmpty)
        btnClearAll = findViewById(R.id.btnClearDownloads)

        val btnBack: ImageButton = findViewById(R.id.btnDownloadsBack)
        btnBack.setBackgroundResource(ThemeHelper.getToolbarButtonBackground(this))
        btnBack.imageTintList = ColorStateList.valueOf(ThemeHelper.getTextPrimaryColor(this))
        FocusAnimationHelper.applyAll(btnBack, btnClearAll)
        btnBack.setOnClickListener { finishSafely() }

        btnClearAll.setOnClickListener {
            AlertDialog.Builder(this, ThemeHelper.getDialogTheme(this))
                .setTitle(R.string.downloads_clear_all)
                .setMessage(R.string.downloads_clear_all_confirm)
                .setPositiveButton(android.R.string.ok) { dialog, _ ->
                    (dialog as? AlertDialog)?.dismissSafely()
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            val tracked = DownloadTracker.getTrackedDownloads(applicationContext)
                            if (tracked.isNotEmpty()) {
                                runCatching {
                                    downloadManager.remove(*tracked.map { it.id }.toLongArray())
                                }
                            }
                            DownloadTracker.clearAll(applicationContext)
                        }
                        if (isFinishing || isDestroyed) return@launch
                        Toast.makeText(applicationContext, R.string.downloads_cleared, Toast.LENGTH_SHORT).show()
                        refreshList()
                    }
                }
                .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                    (dialog as? AlertDialog)?.dismissSafely()
                }
                .show()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val rows = refreshList()
                    if (rows.none { it.isActive }) {
                        break
                    }
                    delay(1500L)
                }
            }
        }
    }

    private suspend fun refreshList(): List<DownloadRowState> {
        val rows = withContext(Dispatchers.IO) { loadDownloadStates() }
        renderRows(rows)
        return rows
    }

    private fun loadDownloadStates(): List<DownloadRowState> {
        val tracked = DownloadTracker.getTrackedDownloads(applicationContext)
        if (tracked.isEmpty()) return emptyList()

        val ids = tracked.map { it.id }.toLongArray()
        val liveById = HashMap<Long, DownloadRowState>()

        var querySucceeded = false
        runCatching {
            downloadManager.query(DownloadManager.Query().setFilterById(*ids))?.use { cursor ->
                querySucceeded = true
                val idCol = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
                val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val downCol = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalCol = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val titleCol = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val mimeCol = cursor.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
                val entryMap = tracked.associateBy { it.id }

                while (cursor.moveToNext()) {
                    val id = if (idCol >= 0) cursor.getLong(idCol) else continue
                    val entry = entryMap[id] ?: continue
                    val status = if (statusCol >= 0) cursor.getInt(statusCol) else DownloadManager.STATUS_FAILED
                    val down = if (downCol >= 0) cursor.getLong(downCol) else 0L
                    val total = if (totalCol >= 0) cursor.getLong(totalCol) else -1L
                    val liveTitle = if (titleCol >= 0) cursor.getString(titleCol).orEmpty() else ""
                    val liveMime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""

                    liveById[id] = DownloadRowState(
                        entry = entry,
                        status = status,
                        downloadedBytes = down,
                        totalBytes = total,
                        displayTitle = liveTitle.ifBlank { entry.title },
                        mimeType = DownloadFormatHelper.normalizeMimeType(liveMime.ifBlank { entry.mimeType })
                    )
                }
            }
        }

        // Prune IDs removed externally from the system DownloadManager only after a valid query
        if (querySucceeded) {
            val staleIds = tracked.map { it.id }.filterNot { liveById.containsKey(it) }
            staleIds.forEach { DownloadTracker.removeDownloadId(applicationContext, it) }
        }

        return if (querySucceeded) {
            tracked.mapNotNull { liveById[it.id] }
        } else {
            tracked.map { entry ->
                DownloadRowState(
                    entry = entry,
                    status = DownloadManager.STATUS_PAUSED,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    displayTitle = entry.title,
                    mimeType = entry.mimeType
                )
            }
        }
    }

    private fun renderRows(rows: List<DownloadRowState>) {
        val focusedIndex = (0 until container.childCount).firstOrNull { i ->
            val child = container.getChildAt(i)
            child.hasFocus() || child.findFocus() != null
        } ?: -1
        val hadRowFocus = focusedIndex >= 0
        val focusedChildId = if (hadRowFocus) {
            container.getChildAt(focusedIndex)?.findFocus()?.id ?: R.id.downloadRowContent
        } else {
            R.id.downloadRowContent
        }

        container.removeAllViews()
        emptyView.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        btnClearAll.isEnabled = rows.isNotEmpty()
        btnClearAll.alpha = if (rows.isNotEmpty()) 1.0f else 0.4f

        val inflater = LayoutInflater.from(this)
        val textPrimary = ThemeHelper.getTextPrimaryColor(this)
        val textSecondary = ThemeHelper.getTextSecondaryColor(this)
        val accentColor = ThemeHelper.getAccentColor(this)
        val itemBg = ThemeHelper.getFocusableItemBackground(this)
        val btnBg = ThemeHelper.getToolbarButtonBackground(this)
        val badgeBg = ThemeHelper.getStepBadgeBackground(this)

        rows.forEachIndexed { index, rowState ->
            val rowView = inflater.inflate(R.layout.item_download_entry, container, false)
            val rowContent = rowView.findViewById<View>(R.id.downloadRowContent)
            val ivIcon = rowView.findViewById<ImageView>(R.id.ivDownloadIcon)
            val tvTitle = rowView.findViewById<TextView>(R.id.tvDownloadTitle)
            val tvStatus = rowView.findViewById<TextView>(R.id.tvDownloadStatus)
            val pbProgress = rowView.findViewById<ProgressBar>(R.id.pbDownloadProgress)
            val tvMeta = rowView.findViewById<TextView>(R.id.tvDownloadMeta)
            val btnDelete = rowView.findViewById<ImageButton>(R.id.btnDeleteDownload)

            rowContent.setBackgroundResource(itemBg)
            ivIcon.imageTintList = ColorStateList.valueOf(accentColor)
            tvTitle.text = rowState.displayTitle
            tvTitle.setTextColor(textPrimary)
            tvStatus.setBackgroundResource(badgeBg)
            tvStatus.setTextColor(
                when (rowState.status) {
                    DownloadManager.STATUS_FAILED -> 0xFFFF6B6B.toInt()
                    else -> accentColor
                }
            )
            tvMeta.setTextColor(textSecondary)
            btnDelete.setBackgroundResource(btnBg)
            btnDelete.imageTintList = ColorStateList.valueOf(textSecondary)

            val percent = DownloadFormatHelper.computeProgressPercent(rowState.downloadedBytes, rowState.totalBytes)
            tvStatus.text = when (rowState.status) {
                DownloadManager.STATUS_PENDING -> getString(R.string.downloads_status_pending)
                DownloadManager.STATUS_RUNNING -> if (percent >= 0) "$percent%" else getString(R.string.downloads_status_downloading)
                DownloadManager.STATUS_PAUSED -> getString(R.string.downloads_status_paused)
                DownloadManager.STATUS_SUCCESSFUL -> getString(R.string.downloads_status_complete)
                else -> getString(R.string.downloads_status_failed)
            }

            if (rowState.isActive) {
                pbProgress.visibility = View.VISIBLE
                pbProgress.isIndeterminate = percent < 0
                if (percent >= 0) {
                    pbProgress.progress = percent
                }
            } else {
                pbProgress.visibility = View.GONE
            }

            val host = UrlUtils.hostOf(rowState.entry.url)
            val sizeText = when {
                rowState.totalBytes > 0L && rowState.isActive -> {
                    "${DownloadFormatHelper.formatBytes(rowState.downloadedBytes)} / ${DownloadFormatHelper.formatBytes(rowState.totalBytes)}"
                }
                rowState.totalBytes > 0L -> DownloadFormatHelper.formatBytes(rowState.totalBytes)
                rowState.downloadedBytes > 0L -> DownloadFormatHelper.formatBytes(rowState.downloadedBytes)
                else -> ""
            }
            tvMeta.text = listOf(sizeText, host).filter { it.isNotBlank() }.joinToString(" · ")

            FocusAnimationHelper.applyAll(rowContent, btnDelete)
            if (!hasRenderedOnce) {
                FocusAnimationHelper.animateEntrance(rowView, index)
            }

            rowContent.setOnClickListener {
                openDownload(rowState)
            }
            rowContent.setOnLongClickListener {
                confirmDeleteDownload(rowState)
                true
            }
            btnDelete.setOnClickListener {
                confirmDeleteDownload(rowState)
            }

            container.addView(rowView)
        }

        if (rows.isNotEmpty() && (!hasRenderedOnce || hadRowFocus)) {
            val targetIdx = if (focusedIndex >= 0) focusedIndex.coerceIn(0, container.childCount - 1) else 0
            val targetChild = container.getChildAt(targetIdx)
            val restoreId = if (focusedChildId == R.id.btnDeleteDownload) R.id.btnDeleteDownload else R.id.downloadRowContent
            targetChild?.findViewById<View>(restoreId)?.requestFocus()
                ?: targetChild?.findViewById<View>(R.id.downloadRowContent)?.requestFocus()
        }
        hasRenderedOnce = true
    }

    private fun openDownload(rowState: DownloadRowState) {
        if (rowState.status != DownloadManager.STATUS_SUCCESSFUL) {
            Toast.makeText(this, R.string.downloads_not_ready, Toast.LENGTH_SHORT).show()
            return
        }
        val uri = runCatching { downloadManager.getUriForDownloadedFile(rowState.entry.id) }.getOrNull()
        if (uri == null) {
            Toast.makeText(this, R.string.downloads_open_error, Toast.LENGTH_SHORT).show()
            return
        }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, rowState.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(viewIntent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.downloads_no_app_to_open, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, R.string.downloads_open_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDeleteDownload(rowState: DownloadRowState) {
        AlertDialog.Builder(this, ThemeHelper.getDialogTheme(this))
            .setTitle(R.string.downloads_delete_action)
            .setMessage(getString(R.string.downloads_delete_confirm, rowState.displayTitle))
            .setPositiveButton(android.R.string.ok) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely()
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching { downloadManager.remove(rowState.entry.id) }
                        DownloadTracker.removeDownloadId(applicationContext, rowState.entry.id)
                    }
                    if (isFinishing || isDestroyed) return@launch
                    Toast.makeText(applicationContext, R.string.downloads_deleted, Toast.LENGTH_SHORT).show()
                    refreshList()
                }
            }
            .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                (dialog as? AlertDialog)?.dismissSafely()
            }
            .show()
    }
}
