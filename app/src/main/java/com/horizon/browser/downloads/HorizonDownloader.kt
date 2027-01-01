package com.horizon.browser.downloads

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Lifecycle state for a managed download.
 */
enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

/**
 * Immutable UI-observable snapshot of a single download item.
 */
data class DownloadItem(
    val id: String,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val validator: String? = null,
    val savedUri: String? = null,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    /** Progress in [0f, 1f], or `null` when total size is unknown. */
    val progress: Float?
        get() = if (totalBytes > 0L) {
            (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
}

/**
 * Crash-proof, ultra-slow-network-resilient HTTP/HTTPS downloader.
 *
 * Implements the 3-timer physics model:
 * 1. Connect timeout: [CONNECT_TIMEOUT_MS] (20,000 ms, tolerant of high-RTT 2G/satellite).
 * 2. Read / idle stall watchdog: [READ_STALL_TIMEOUT_MS] (25,000 ms zero-byte progress timeout;
 *    never aborts a healthy slow-drip download delivering bytes before the stall window elapses).
 * 3. No tight total wall-clock abort.
 *
 * Compression + Resume correctness:
 * - Fresh request (`from == 0L`): does NOT set `Accept-Encoding: identity` so `HttpURLConnection`
 *   negotiates transparent gzip automatically.
 * - Resumed request (`from > 0L`): sets `Accept-Encoding: identity`, `Range: bytes=$from-`, and
 *   `If-Range: $validator` (when a validator is known).
 * - Parses total size from `Content-Range` when HTTP 206 omits `Content-Length`.
 * - Preserves the previous `validator` if HTTP 206 omits `ETag` / `Last-Modified`.
 * - On HTTP 416 Range Not Satisfiable: deletes partial file and automatically retries once from `0L`.
 * - Strict redirect allowlist: [ALLOWED_REDIRECT_CODES] up to [MAX_REDIRECT_HOPS] hops, blocking
 *   HTTPS -> HTTP downgrades.
 */
class HorizonDownloader(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val userAgent: String = DEFAULT_USER_AGENT
) {
    private val appContext: Context = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val partialDir: File = File(appContext.filesDir, PARTIAL_DIR_NAME).apply { mkdirs() }
    private val notificationManager = NotificationManagerCompat.from(appContext)

    private val _downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeConnections = ConcurrentHashMap<String, HttpURLConnection>()
    private val stateLock = Any()

    init {
        ensureNotificationChannel()
        restorePersistedItems()
    }

    /**
     * Enqueues a new download and immediately begins transferring on [scope].
     * Returns the newly created [DownloadItem.id].
     */
    fun enqueue(
        url: String,
        suggestedFileName: String? = null,
        mimeType: String? = null,
        referer: String? = null
    ): String {
        val cleanUrl = url.trim()
        require(isSupportedHttpUrl(cleanUrl)) { "Unsupported download URL scheme: $cleanUrl" }

        val id = UUID.randomUUID().toString()
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: guessMimeType(cleanUrl)
        val resolvedName = sanitizeFileName(
            suggestedFileName?.takeIf { it.isNotBlank() } ?: deriveFileNameFromUrl(cleanUrl, resolvedMime)
        )
        val now = System.currentTimeMillis()
        val item = DownloadItem(
            id = id,
            url = cleanUrl,
            fileName = resolvedName,
            mimeType = resolvedMime,
            status = DownloadStatus.QUEUED,
            createdAtMs = now,
            updatedAtMs = now
        )

        synchronized(stateLock) {
            _downloads.update { listOf(item) + it }
            persistItemsLocked()
        }

        launchDownload(id, referer = referer)
        return id
    }

    /**
     * Pauses an active or queued download while preserving its partial file and validator.
     */
    fun pause(id: String) {
        activeJobs.remove(id)?.cancel()
        disconnectQuietly(id)

        val partialSize = partialFile(id).takeIf { it.exists() }?.length()
        updateItem(id) { item ->
            if (item.status == DownloadStatus.COMPLETED || item.status == DownloadStatus.CANCELLED) {
                item
            } else {
                item.copy(
                    bytesDownloaded = partialSize ?: item.bytesDownloaded,
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.PAUSED,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }
        getItem(id)?.let { showNotification(it, ongoing = false) }
    }

    /**
     * Resumes a paused or failed download from its existing partial byte offset.
     */
    fun resume(id: String, referer: String? = null) {
        val item = getItem(id) ?: return
        if (item.status == DownloadStatus.COMPLETED || item.status == DownloadStatus.DOWNLOADING) {
            return
        }
        val partialSize = partialFile(id).takeIf { it.exists() }?.length() ?: 0L
        updateItem(id) {
            it.copy(
                bytesDownloaded = partialSize,
                speedBytesPerSec = 0L,
                status = DownloadStatus.QUEUED,
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        launchDownload(id, referer = referer)
    }

    /**
     * Retries a failed or cancelled download, keeping partial data when still present.
     */
    fun retry(id: String, referer: String? = null) {
        resume(id, referer = referer)
    }

    /**
     * Cancels a download, deletes any partial staging file, and dismisses its notification.
     */
    fun cancel(id: String) {
        activeJobs.remove(id)?.cancel()
        disconnectQuietly(id)
        deletePartialFile(id)

        updateItem(id) { item ->
            if (item.status == DownloadStatus.COMPLETED) {
                item
            } else {
                item.copy(
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.CANCELLED,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }
        cancelNotification(id)
    }

    /**
     * Cancels (if active) and removes a download entry from the list and persisted store.
     */
    fun remove(id: String) {
        activeJobs.remove(id)?.cancel()
        disconnectQuietly(id)
        deletePartialFile(id)
        cancelNotification(id)

        synchronized(stateLock) {
            _downloads.update { list -> list.filterNot { it.id == id } }
            persistItemsLocked()
        }
    }

    private fun launchDownload(id: String, referer: String?) {
        activeJobs.remove(id)?.cancel()
        val job = scope.launch {
            try {
                executeDownload(id, referer = referer)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                handleFailure(id, t)
            } finally {
                activeConnections.remove(id)?.disconnect()
                activeJobs.remove(id)
            }
        }
        activeJobs[id] = job
    }

    private suspend fun executeDownload(id: String, referer: String?) {
        var retriedFrom416 = false

        while (true) {
            val current = getItem(id) ?: return
            val partFile = partialFile(id)
            var from = if (partFile.exists()) partFile.length() else 0L
            var previousValidator = current.validator

            updateItem(id) {
                it.copy(
                    bytesDownloaded = from,
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.DOWNLOADING,
                    errorMessage = null,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            getItem(id)?.let { showNotification(it, ongoing = true) }

            val connectionResult = openWithRedirects(
                id = id,
                initialUrl = current.url,
                from = from,
                validator = previousValidator,
                referer = referer
            )
            val conn = connectionResult.connection
            activeConnections[id] = conn

            try {
                val code = conn.responseCode

                if (code == HttpURLConnection.HTTP_PARTIAL /* 206 */) {
                    val contentRangeHeader = conn.getHeaderField("Content-Range")
                    val parsedRange = parseContentRange(contentRangeHeader)

                    // If server returned a mismatched starting offset, restart cleanly from 0.
                    if (parsedRange != null && parsedRange.start != null && parsedRange.start != from) {
                        conn.disconnect()
                        deletePartialFile(id)
                        updateItem(id) {
                            it.copy(
                                bytesDownloaded = 0L,
                                validator = null,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        }
                        if (!retriedFrom416) {
                            retriedFrom416 = true
                            continue
                        } else {
                            throw IOException("Server returned mismatched Content-Range: $contentRangeHeader")
                        }
                    }

                    // Preserve previous validator if 206 omits ETag / Last-Modified.
                    val responseValidator = extractValidator(conn) ?: previousValidator
                    // Parse total size from Content-Range when 206 omits Content-Length.
                    val contentLength = conn.contentLengthLong
                    val totalBytes = when {
                        parsedRange?.total != null && parsedRange.total > 0L -> parsedRange.total
                        contentLength >= 0L -> from + contentLength
                        else -> current.totalBytes
                    }

                    val resolvedMime = normalizeMimeType(conn.contentType) ?: current.mimeType
                    val resolvedName = extractFileNameFromDisposition(conn.getHeaderField("Content-Disposition"))
                        ?.let(::sanitizeFileName)
                        ?: current.fileName

                    updateItem(id) {
                        it.copy(
                            fileName = resolvedName,
                            mimeType = resolvedMime,
                            totalBytes = totalBytes,
                            validator = responseValidator,
                            bytesDownloaded = from,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }

                    streamToFile(
                        id = id,
                        conn = conn,
                        inputStream = conn.inputStream,
                        partFile = partFile,
                        startOffset = from,
                        append = true,
                        totalBytes = totalBytes
                    )
                    finalizeDownload(id, partFile)
                    return
                } else if (code == HttpURLConnection.HTTP_OK /* 200 */) {
                    // Server sent full representation (fresh download or ignored Range/If-Range).
                    if (from > 0L) {
                        deletePartialFile(id)
                        from = 0L
                    }

                    val responseValidator = extractValidator(conn)
                    val contentLength = conn.contentLengthLong
                    val totalBytes = if (contentLength >= 0L) contentLength else -1L
                    val resolvedMime = normalizeMimeType(conn.contentType) ?: current.mimeType
                    val resolvedName = extractFileNameFromDisposition(conn.getHeaderField("Content-Disposition"))
                        ?.let(::sanitizeFileName)
                        ?: current.fileName

                    updateItem(id) {
                        it.copy(
                            fileName = resolvedName,
                            mimeType = resolvedMime,
                            totalBytes = totalBytes,
                            validator = responseValidator,
                            bytesDownloaded = 0L,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }

                    streamToFile(
                        id = id,
                        conn = conn,
                        inputStream = conn.inputStream,
                        partFile = partFile,
                        startOffset = 0L,
                        append = false,
                        totalBytes = totalBytes
                    )
                    finalizeDownload(id, partFile)
                    return
                } else if (code == HTTP_RANGE_NOT_SATISFIABLE /* 416 */) {
                    conn.disconnect()
                    deletePartialFile(id)
                    previousValidator = null
                    updateItem(id) {
                        it.copy(
                            bytesDownloaded = 0L,
                            totalBytes = -1L,
                            validator = null,
                            speedBytesPerSec = 0L,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    if (!retriedFrom416) {
                        retriedFrom416 = true
                        continue
                    } else {
                        throw IOException("HTTP 416 Range Not Satisfiable after retry from 0L")
                    }
                } else {
                    val message = conn.responseMessage?.takeIf { it.isNotBlank() } ?: "HTTP error"
                    throw IOException("HTTP $code $message")
                }
            } finally {
                activeConnections.remove(id)
                conn.disconnect()
            }
        }
    }

    /**
     * Opens an HTTP/HTTPS connection following only [ALLOWED_REDIRECT_CODES] up to
     * [MAX_REDIRECT_HOPS] hops while rejecting HTTPS -> HTTP downgrades.
     */
    private fun openWithRedirects(
        id: String,
        initialUrl: String,
        from: Long,
        validator: String?,
        referer: String?
    ): RedirectResult {
        var currentUrl = parseHttpUrl(initialUrl)
        var hops = 0

        while (true) {
            val conn = (currentUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_STALL_TIMEOUT_MS
                useCaches = false
                setRequestProperty("User-Agent", userAgent)
                if (!referer.isNullOrBlank()) {
                    setRequestProperty("Referer", referer)
                }

                // Compression + Resume correctness:
                // Fresh (from == 0L): omit Accept-Encoding so HttpURLConnection negotiates gzip transparently.
                // Resumed (from > 0L): force identity encoding so byte offsets remain exact.
                if (from > 0L) {
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Range", "bytes=$from-")
                    if (!validator.isNullOrBlank()) {
                        setRequestProperty("If-Range", validator)
                    }
                }
            }

            activeConnections[id] = conn
            val code = try {
                conn.responseCode
            } catch (e: IOException) {
                activeConnections.remove(id)
                conn.disconnect()
                throw e
            }

            if (code in ALLOWED_REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                activeConnections.remove(id)
                conn.disconnect()

                if (location.isNullOrBlank()) {
                    throw IOException("Redirect ($code) missing Location header")
                }
                if (hops >= MAX_REDIRECT_HOPS) {
                    throw IOException("Too many redirects (exceeded $MAX_REDIRECT_HOPS hops)")
                }

                val nextUrl = try {
                    URL(currentUrl, location)
                } catch (e: MalformedURLException) {
                    throw IOException("Malformed redirect URL: $location", e)
                }

                val nextProtocol = nextUrl.protocol.lowercase()
                if (nextProtocol != "http" && nextProtocol != "https") {
                    throw IOException("Blocked redirect to unsupported protocol: $nextProtocol")
                }
                if (currentUrl.protocol.equals("https", ignoreCase = true) &&
                    nextProtocol == "http"
                ) {
                    throw IOException("Blocked insecure HTTPS to HTTP redirect downgrade")
                }

                currentUrl = nextUrl
                hops++
                continue
            }

            return RedirectResult(connection = conn, finalUrl = currentUrl.toString())
        }
    }

    /**
     * Streams bytes from [inputStream] into [partFile] under the 25s zero-byte idle stall watchdog.
     * Healthy slow-drip downloads that deliver bytes before [READ_STALL_TIMEOUT_MS] elapses
     * continue indefinitely with no tight total wall-clock abort.
     */
    private suspend fun streamToFile(
        id: String,
        conn: HttpURLConnection,
        inputStream: InputStream,
        partFile: File,
        startOffset: Long,
        append: Boolean,
        totalBytes: Long
    ) {
        partFile.parentFile?.mkdirs()

        val lastProgressElapsedMs = java.util.concurrent.atomic.AtomicLong(SystemClock.elapsedRealtime())
        val watchdogStalled = java.util.concurrent.atomic.AtomicBoolean(false)

        // Independent idle stall watchdog: disconnects only if zero bytes arrive for >= 25,000 ms.
        val watchdogJob = scope.launch {
            while (isActive) {
                delay(WATCHDOG_POLL_INTERVAL_MS)
                val idleMs = SystemClock.elapsedRealtime() - lastProgressElapsedMs.get()
                if (idleMs >= READ_STALL_TIMEOUT_MS) {
                    watchdogStalled.set(true)
                    try {
                        conn.disconnect()
                    } catch (_: Throwable) {
                        // Best-effort abort to unblock stalled read().
                    }
                    break
                }
            }
        }

        var downloaded = startOffset
        var lastEmitElapsedMs = SystemClock.elapsedRealtime()
        var lastEmitBytes = downloaded
        var lastNotifyElapsedMs = lastEmitElapsedMs
        val buffer = ByteArray(STREAM_BUFFER_SIZE)

        try {
            inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    while (true) {
                        if (!scope.isActive) {
                            throw CancellationException("Downloader scope cancelled")
                        }

                        val readCount = try {
                            input.read(buffer)
                        } catch (e: SocketTimeoutException) {
                            throw IOException(
                                "Idle stall: no bytes received for ${READ_STALL_TIMEOUT_MS}ms",
                                e
                            )
                        } catch (e: IOException) {
                            if (watchdogStalled.get()) {
                                throw IOException(
                                    "Idle stall: no bytes received for ${READ_STALL_TIMEOUT_MS}ms",
                                    e
                                )
                            }
                            throw e
                        }

                        if (readCount == -1) break
                        if (readCount == 0) continue

                        // Any non-zero byte delivery resets the idle stall watchdog.
                        lastProgressElapsedMs.set(SystemClock.elapsedRealtime())

                        output.write(buffer, 0, readCount)
                        downloaded += readCount

                        val now = SystemClock.elapsedRealtime()
                        val deltaMs = now - lastEmitElapsedMs
                        if (deltaMs >= UI_EMIT_INTERVAL_MS) {
                            val deltaBytes = max(0L, downloaded - lastEmitBytes)
                            val speed = (deltaBytes * 1000L) / max(1L, deltaMs)
                            lastEmitElapsedMs = now
                            lastEmitBytes = downloaded

                            updateItem(id, persist = false) {
                                it.copy(
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = speed,
                                    status = DownloadStatus.DOWNLOADING,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            }

                            if (now - lastNotifyElapsedMs >= NOTIFICATION_UPDATE_INTERVAL_MS) {
                                lastNotifyElapsedMs = now
                                getItem(id)?.let { showNotification(it, ongoing = true) }
                            }
                        }
                    }
                    output.flush()
                }
            }
        } finally {
            watchdogJob.cancel()
        }

        val finalTotal = if (totalBytes > 0L) max(totalBytes, downloaded) else downloaded
        updateItem(id, persist = true) {
            it.copy(
                bytesDownloaded = downloaded,
                totalBytes = finalTotal,
                speedBytesPerSec = 0L,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    /**
     * Publishes the completed staging file to `MediaStore.Downloads` (API 29+) or app-external
     * Downloads directory (API 26-28), then removes the staging file.
     */
    private fun finalizeDownload(id: String, partFile: File) {
        val item = getItem(id) ?: return
        if (!partFile.exists()) {
            throw IOException("Staging file missing at completion: ${partFile.name}")
        }

        val savedUri: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(item, partFile)
        } else {
            saveViaLegacyExternalDownloads(item, partFile)
        }

        deletePartialFile(id)

        updateItem(id) {
            it.copy(
                bytesDownloaded = partFile.length().takeIf { len -> len > 0L } ?: it.bytesDownloaded,
                totalBytes = if (it.totalBytes > 0L) it.totalBytes else it.bytesDownloaded,
                speedBytesPerSec = 0L,
                status = DownloadStatus.COMPLETED,
                savedUri = savedUri.toString(),
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        getItem(id)?.let { showNotification(it, ongoing = false) }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveViaMediaStore(item: DownloadItem, sourceFile: File): Uri {
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, item.fileName)
            put(MediaStore.Downloads.MIME_TYPE, item.mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Failed to create MediaStore.Downloads entry for ${item.fileName}")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = STREAM_BUFFER_SIZE)
                }
                out.flush()
            } ?: throw IOException("Failed to open output stream for $uri")

            val completeValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, completeValues, null, null)
            return uri
        } catch (t: Throwable) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
                // Best-effort cleanup of incomplete MediaStore row.
            }
            throw t
        }
    }

    private fun saveViaLegacyExternalDownloads(item: DownloadItem, sourceFile: File): Uri {
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, "downloads")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Unable to create Downloads directory: ${dir.absolutePath}")
        }

        val destFile = resolveUniqueFile(dir, item.fileName)
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(destFile, false).use { out ->
                input.copyTo(out, bufferSize = STREAM_BUFFER_SIZE)
                out.flush()
            }
        }
        return Uri.fromFile(destFile)
    }

    private fun handleFailure(id: String, error: Throwable) {
        val partialSize = partialFile(id).takeIf { it.exists() }?.length()
        updateItem(id) { item ->
            if (item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.CANCELLED) {
                item
            } else {
                item.copy(
                    bytesDownloaded = partialSize ?: item.bytesDownloaded,
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.FAILED,
                    errorMessage = error.message ?: error.javaClass.simpleName,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }
        getItem(id)?.let { showNotification(it, ongoing = false) }
    }

    private fun ensureNotificationChannel() {
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val existing = manager.getNotificationChannel(NOTIFICATION_CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            NOTIFICATION_CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Horizon Browser download progress and completion status"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun showNotification(item: DownloadItem, ongoing: Boolean) {
        val notificationId = item.id.hashCode()
        val builder = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(
                when (item.status) {
                    DownloadStatus.COMPLETED -> android.R.drawable.stat_sys_download_done
                    DownloadStatus.FAILED -> android.R.drawable.stat_notify_error
                    else -> android.R.drawable.stat_sys_download
                }
            )
            .setContentTitle(item.fileName)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)

        when (item.status) {
            DownloadStatus.QUEUED -> {
                builder.setContentText("Queued…")
                builder.setProgress(0, 0, true)
            }
            DownloadStatus.DOWNLOADING -> {
                val pct = item.progress?.let { (it * 100f).toInt() }
                val speedText = if (item.speedBytesPerSec > 0L) " • ${formatBytes(item.speedBytesPerSec)}/s" else ""
                if (pct != null) {
                    builder.setContentText("$pct% • ${formatBytes(item.bytesDownloaded)} / ${formatBytes(item.totalBytes)}$speedText")
                    builder.setProgress(100, pct, false)
                } else {
                    builder.setContentText("${formatBytes(item.bytesDownloaded)}$speedText")
                    builder.setProgress(0, 0, true)
                }
            }
            DownloadStatus.PAUSED -> {
                builder.setContentText("Paused (${formatBytes(item.bytesDownloaded)})")
            }
            DownloadStatus.COMPLETED -> {
                builder.setContentText("Download complete (${formatBytes(item.bytesDownloaded)})")
            }
            DownloadStatus.FAILED -> {
                builder.setContentText(item.errorMessage ?: "Download failed")
            }
            DownloadStatus.CANCELLED -> {
                cancelNotification(item.id)
                return
            }
        }

        try {
            notificationManager.notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted on Android 13+; continue download silently.
        }
    }

    private fun cancelNotification(id: String) {
        try {
            notificationManager.cancel(id.hashCode())
        } catch (_: SecurityException) {
            // Ignore when notification permission is absent.
        }
    }

    private fun getItem(id: String): DownloadItem? = _downloads.value.firstOrNull { it.id == id }

    private fun updateItem(
        id: String,
        persist: Boolean = true,
        transform: (DownloadItem) -> DownloadItem
    ) {
        synchronized(stateLock) {
            _downloads.update { list ->
                list.map { if (it.id == id) transform(it) else it }
            }
            if (persist) {
                persistItemsLocked()
            }
        }
    }

    private fun persistItemsLocked() {
        val array = JSONArray()
        for (item in _downloads.value) {
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("url", item.url)
                    put("fileName", item.fileName)
                    put("mimeType", item.mimeType)
                    put("bytesDownloaded", item.bytesDownloaded)
                    put("totalBytes", item.totalBytes)
                    put("status", item.status.name)
                    if (item.validator != null) put("validator", item.validator)
                    if (item.savedUri != null) put("savedUri", item.savedUri)
                    if (item.errorMessage != null) put("errorMessage", item.errorMessage)
                    put("createdAtMs", item.createdAtMs)
                    put("updatedAtMs", item.updatedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_ITEMS_JSON, array.toString()).apply()
    }

    private fun restorePersistedItems() {
        val raw = prefs.getString(KEY_ITEMS_JSON, null) ?: return
        val restored = mutableListOf<DownloadItem>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                val url = obj.optString("url").takeIf { it.isNotBlank() } ?: continue
                val parsedStatus = runCatching {
                    DownloadStatus.valueOf(obj.optString("status"))
                }.getOrDefault(DownloadStatus.PAUSED)
                // Any in-flight download interrupted by process death becomes PAUSED and resumable.
                val safeStatus = when (parsedStatus) {
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> DownloadStatus.PAUSED
                    else -> parsedStatus
                }
                val partFile = partialFile(id)
                val persistedBytes = obj.optLong("bytesDownloaded", 0L)
                val actualBytes = if (safeStatus != DownloadStatus.COMPLETED && partFile.exists()) {
                    partFile.length()
                } else {
                    persistedBytes
                }

                restored.add(
                    DownloadItem(
                        id = id,
                        url = url,
                        fileName = obj.optString("fileName", "download.bin"),
                        mimeType = obj.optString("mimeType", "application/octet-stream"),
                        bytesDownloaded = actualBytes,
                        totalBytes = obj.optLong("totalBytes", -1L),
                        speedBytesPerSec = 0L,
                        status = safeStatus,
                        validator = obj.optString("validator").takeIf { it.isNotBlank() },
                        savedUri = obj.optString("savedUri").takeIf { it.isNotBlank() },
                        errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
                        createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                        updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                    )
                )
            }
        } catch (_: Throwable) {
            // Corrupt metadata should never crash startup.
        }
        _downloads.value = restored
    }

    private fun partialFile(id: String): File = File(partialDir, "$id.part")

    private fun deletePartialFile(id: String) {
        try {
            val file = partialFile(id)
            if (file.exists()) {
                file.delete()
            }
        } catch (_: Throwable) {
            // Best-effort delete.
        }
    }

    private fun disconnectQuietly(id: String) {
        try {
            activeConnections.remove(id)?.disconnect()
        } catch (_: Throwable) {
            // Best-effort disconnect.
        }
    }

    private data class RedirectResult(
        val connection: HttpURLConnection,
        val finalUrl: String
    )

    internal data class ContentRangeInfo(
        val start: Long?,
        val end: Long?,
        val total: Long?
    )

    companion object {
        const val CONNECT_TIMEOUT_MS: Int = 20_000
        const val READ_STALL_TIMEOUT_MS: Int = 25_000
        const val MAX_REDIRECT_HOPS: Int = 10
        val ALLOWED_REDIRECT_CODES: Set<Int> = setOf(301, 302, 303, 307, 308)

        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val WATCHDOG_POLL_INTERVAL_MS = 2_000L
        private const val UI_EMIT_INTERVAL_MS = 250L
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 1_000L
        private const val STREAM_BUFFER_SIZE = 16 * 1024

        private const val PREFS_NAME = "horizon_downloader_store"
        private const val KEY_ITEMS_JSON = "items_json"
        private const val PARTIAL_DIR_NAME = "horizon_downloads_partial"
        private const val NOTIFICATION_CHANNEL_ID = "horizon_downloads"
        private const val NOTIFICATION_CHANNEL_NAME = "Downloads"
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) HorizonBrowser/1.0 Mobile Safari/537.36"

        private val CONTENT_RANGE_REGEX =
            Regex("""bytes\s+(?:(\d+)-(\d+)|\*)/(\d+|\*)""", RegexOption.IGNORE_CASE)
        private val FILENAME_STAR_REGEX =
            Regex("""filename\*\s*=\s*(?:UTF-8''|utf-8'')([^;]+)""")
        private val FILENAME_REGEX =
            Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)

        internal fun parseContentRange(header: String?): ContentRangeInfo? {
            if (header.isNullOrBlank()) return null
            val match = CONTENT_RANGE_REGEX.find(header.trim()) ?: return null
            val start = match.groupValues[1].toLongOrNull()
            val end = match.groupValues[2].toLongOrNull()
            val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
            return ContentRangeInfo(start = start, end = end, total = total)
        }

        private fun extractValidator(conn: HttpURLConnection): String? {
            val eTag = conn.getHeaderField("ETag")?.trim()
            if (!eTag.isNullOrEmpty() && !eTag.startsWith("W/", ignoreCase = false)) {
                return eTag
            }
            val lastModified = conn.getHeaderField("Last-Modified")?.trim()
            if (!lastModified.isNullOrEmpty()) {
                return lastModified
            }
            return eTag?.takeIf { it.isNotEmpty() }
        }

        private fun isSupportedHttpUrl(url: String): Boolean {
            return try {
                val parsed = URL(url)
                val proto = parsed.protocol.lowercase()
                proto == "http" || proto == "https"
            } catch (_: MalformedURLException) {
                false
            }
        }

        private fun parseHttpUrl(url: String): URL {
            val parsed = URL(url)
            val proto = parsed.protocol.lowercase()
            if (proto != "http" && proto != "https") {
                throw IOException("Unsupported URL protocol: $proto")
            }
            return parsed
        }

        private fun extractFileNameFromDisposition(disposition: String?): String? {
            if (disposition.isNullOrBlank()) return null
            FILENAME_STAR_REGEX.find(disposition)?.groupValues?.getOrNull(1)?.let { encoded ->
                val decoded = runCatching { java.net.URLDecoder.decode(encoded.trim(), "UTF-8") }
                    .getOrNull()
                if (!decoded.isNullOrBlank()) return decoded
            }
            return FILENAME_REGEX.find(disposition)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it.isNotBlank() }
        }

        private fun deriveFileNameFromUrl(url: String, mimeType: String): String {
            val pathSegment = runCatching { Uri.parse(url).lastPathSegment }.getOrNull()
                ?.takeIf { it.isNotBlank() }
            if (pathSegment != null) {
                return pathSegment
            }
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            return if (!ext.isNullOrBlank()) "download.$ext" else "download.bin"
        }

        private fun guessMimeType(url: String): String {
            val ext = MimeTypeMap.getFileExtensionFromUrl(url)?.lowercase()
            if (!ext.isNullOrBlank()) {
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
            }
            return "application/octet-stream"
        }

        private fun normalizeMimeType(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            return raw.substringBefore(';').trim().takeIf { it.isNotBlank() }
        }

        private fun sanitizeFileName(raw: String): String {
            val cleaned = raw
                .replace(Regex("""[\\/:*?"<>|\x00-\x1F]"""), "_")
                .trim()
                .trim('.')
            return if (cleaned.isEmpty()) "download.bin" else cleaned.take(180)
        }

        private fun resolveUniqueFile(dir: File, fileName: String): File {
            val candidate = File(dir, fileName)
            if (!candidate.exists()) return candidate
            val dot = fileName.lastIndexOf('.')
            val base = if (dot > 0) fileName.substring(0, dot) else fileName
            val ext = if (dot > 0) fileName.substring(dot) else ""
            var index = 1
            while (true) {
                val next = File(dir, "$base ($index)$ext")
                if (!next.exists()) return next
                index++
            }
        }

        private fun formatBytes(bytes: Long): String {
            val value = max(0L, bytes)
            return when {
                value < 1024L -> "$value B"
                value < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", value / 1024.0)
                value < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", value / (1024.0 * 1024.0))
                else -> String.format(Locale.US, "%.2f GB", value / (1024.0 * 1024.0 * 1024.0))
            }
        }
    }
}
