package com.tdpham.navitvbrowser.util

import android.app.DownloadManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Pure-Kotlin formatting helpers for the TV Downloads list.
 */
object DownloadFormatHelper {
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIdx = 0
        while (value >= 1024.0 && unitIdx < units.lastIndex) {
            value /= 1024.0
            unitIdx++
        }
        return if (unitIdx == 0) {
            "${bytes.toInt()} B"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unitIdx])
        }
    }

    /**
     * Returns 0..100 when total size is known, or -1 for indeterminate progress.
     */
    fun computeProgressPercent(downloadedBytes: Long, totalBytes: Long): Int {
        if (totalBytes <= 0L) return -1
        val safeDown = downloadedBytes.coerceAtLeast(0L)
        return ((safeDown * 100L) / totalBytes).toInt().coerceIn(0, 100)
    }

    fun normalizeMimeType(mimeType: String?): String {
        val clean = mimeType?.trim().orEmpty()
        return clean.ifEmpty { "*/*" }
    }
}

data class TrackedDownload(
    val id: Long,
    val title: String,
    val url: String,
    val mimeType: String,
    val createdAtMs: Long
)

/**
 * Tracks DownloadManager IDs initiated inside NaviTV Browser without requiring
 * broad storage permissions, powering the in-app Android TV Downloads screen.
 */
object DownloadTracker {
    private const val PREFS = "navitv_downloads"
    private const val KEY_ENTRIES = "tracked_entries"
    private const val MAX_ENTRIES = 50

    @Synchronized
    fun recordDownload(
        context: Context,
        id: Long,
        title: String,
        url: String,
        mimeType: String?
    ) {
        if (id < 0L) return
        val existing = getTrackedDownloads(context).filterNot { it.id == id }.toMutableList()
        existing.add(
            0,
            TrackedDownload(
                id = id,
                title = title.ifBlank { url },
                url = url,
                mimeType = DownloadFormatHelper.normalizeMimeType(mimeType),
                createdAtMs = System.currentTimeMillis()
            )
        )
        save(context, existing.take(MAX_ENTRIES))
    }

    @Synchronized
    fun getTrackedDownloads(context: Context): List<TrackedDownload> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ENTRIES, null)
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optLong("id", -1L)
                    if (id < 0L) continue
                    add(
                        TrackedDownload(
                            id = id,
                            title = obj.optString("title"),
                            url = obj.optString("url"),
                            mimeType = DownloadFormatHelper.normalizeMimeType(obj.optString("mime")),
                            createdAtMs = obj.optLong("ts", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun removeDownloadId(context: Context, id: Long) {
        val remaining = getTrackedDownloads(context).filterNot { it.id == id }
        save(context, remaining)
    }

    @Synchronized
    fun clearAll(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ENTRIES)
            .apply()
    }

    fun countActiveDownloads(context: Context): Int {
        val entries = getTrackedDownloads(context)
        if (entries.isEmpty()) return 0
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return 0
        val ids = entries.map { it.id }.toLongArray()
        return runCatching {
            var active = 0
            dm.query(DownloadManager.Query().setFilterById(*ids))?.use { cursor ->
                val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                while (cursor.moveToNext()) {
                    val status = if (statusCol >= 0) cursor.getInt(statusCol) else -1
                    if (status == DownloadManager.STATUS_RUNNING ||
                        status == DownloadManager.STATUS_PENDING ||
                        status == DownloadManager.STATUS_PAUSED
                    ) {
                        active++
                    }
                }
            }
            active
        }.getOrDefault(0)
    }

    private fun save(context: Context, entries: List<TrackedDownload>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("title", entry.title)
                    .put("url", entry.url)
                    .put("mime", entry.mimeType)
                    .put("ts", entry.createdAtMs)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENTRIES, arr.toString())
            .apply()
    }
}
