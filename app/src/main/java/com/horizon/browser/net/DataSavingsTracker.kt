package com.horizon.browser.net

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Immutable snapshot of session and lifetime data-saving metrics.
 */
data class SavingsSnapshot(
    val bytesSavedSession: Long = 0L,
    val bytesSavedLifetime: Long = 0L,
    val requestsBlocked: Long = 0L,
    val cdnRewrites: Long = 0L,
    val fontBytesSaved: Long = 0L,
)

/**
 * Tracks session and lifetime bandwidth savings persisted in [SharedPreferences].
 */
class DataSavingsTracker(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _snapshot = MutableStateFlow(loadInitialSnapshot())
    val snapshot: StateFlow<SavingsSnapshot> = _snapshot.asStateFlow()

    @Synchronized
    fun recordBlockedRequest(estimatedBytesSaved: Long) {
        val delta = estimatedBytesSaved.coerceAtLeast(0L)
        val current = _snapshot.value
        val updated = current.copy(
            bytesSavedSession = current.bytesSavedSession + delta,
            bytesSavedLifetime = current.bytesSavedLifetime + delta,
            requestsBlocked = current.requestsBlocked + 1L,
        )
        _snapshot.value = updated
        persist(updated)
    }

    @Synchronized
    fun recordCdnRewrite(bytesSaved: Long) {
        val delta = bytesSaved.coerceAtLeast(0L)
        val current = _snapshot.value
        val updated = current.copy(
            bytesSavedSession = current.bytesSavedSession + delta,
            bytesSavedLifetime = current.bytesSavedLifetime + delta,
            cdnRewrites = current.cdnRewrites + 1L,
        )
        _snapshot.value = updated
        persist(updated)
    }

    @Synchronized
    fun recordFontSaved(bytesSaved: Long) {
        val delta = bytesSaved.coerceAtLeast(0L)
        val current = _snapshot.value
        val updated = current.copy(
            bytesSavedSession = current.bytesSavedSession + delta,
            bytesSavedLifetime = current.bytesSavedLifetime + delta,
            fontBytesSaved = current.fontBytesSaved + delta,
        )
        _snapshot.value = updated
        persist(updated)
    }

    @Synchronized
    fun recordSavedBytes(bytesSaved: Long) {
        val delta = bytesSaved.coerceAtLeast(0L)
        if (delta == 0L) return
        val current = _snapshot.value
        val updated = current.copy(
            bytesSavedSession = current.bytesSavedSession + delta,
            bytesSavedLifetime = current.bytesSavedLifetime + delta,
        )
        _snapshot.value = updated
        persist(updated)
    }

    @Synchronized
    fun resetSession() {
        _snapshot.value = _snapshot.value.copy(bytesSavedSession = 0L)
    }

    @Synchronized
    fun resetAll() {
        val cleared = SavingsSnapshot()
        _snapshot.value = cleared
        prefs.edit().clear().apply()
    }

    private fun loadInitialSnapshot(): SavingsSnapshot {
        return SavingsSnapshot(
            bytesSavedSession = 0L,
            bytesSavedLifetime = prefs.getLong(KEY_BYTES_SAVED_LIFETIME, 0L).coerceAtLeast(0L),
            requestsBlocked = prefs.getLong(KEY_REQUESTS_BLOCKED, 0L).coerceAtLeast(0L),
            cdnRewrites = prefs.getLong(KEY_CDN_REWRITES, 0L).coerceAtLeast(0L),
            fontBytesSaved = prefs.getLong(KEY_FONT_BYTES_SAVED, 0L).coerceAtLeast(0L),
        )
    }

    private fun persist(snapshot: SavingsSnapshot) {
        prefs.edit()
            .putLong(KEY_BYTES_SAVED_LIFETIME, snapshot.bytesSavedLifetime)
            .putLong(KEY_REQUESTS_BLOCKED, snapshot.requestsBlocked)
            .putLong(KEY_CDN_REWRITES, snapshot.cdnRewrites)
            .putLong(KEY_FONT_BYTES_SAVED, snapshot.fontBytesSaved)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "horizon_stats"

        private const val KEY_BYTES_SAVED_LIFETIME = "bytes_saved_lifetime"
        private const val KEY_REQUESTS_BLOCKED = "requests_blocked"
        private const val KEY_CDN_REWRITES = "cdn_rewrites"
        private const val KEY_FONT_BYTES_SAVED = "font_bytes_saved"

        private const val KB = 1024.0
        private const val MB = KB * 1024.0
        private const val GB = MB * 1024.0

        /**
         * Formats a byte count into a human-readable string (e.g., "14.2 MB").
         */
        fun formatBytes(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L).toDouble()
            return when {
                safe < KB -> "${safe.toLong()} B"
                safe < MB -> String.format(Locale.US, "%.1f KB", safe / KB)
                safe < GB -> String.format(Locale.US, "%.1f MB", safe / MB)
                else -> String.format(Locale.US, "%.2f GB", safe / GB)
            }
        }
    }
}
