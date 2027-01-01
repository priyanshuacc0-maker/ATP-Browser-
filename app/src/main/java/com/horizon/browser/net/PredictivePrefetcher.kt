package com.horizon.browser.net

import com.horizon.browser.core.OfflineGenomeVault
import com.horizon.browser.core.UrlCleaner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Time-Shift Predictive Pre-loader.
 *
 * When a user pauses or hovers on links while reading, [PredictivePrefetcher] quietly
 * pulls compact HTML skeletons for up to [MAX_PREFETCH_PER_PAGE] candidate links into
 * [OfflineGenomeVault] using spare BDP tokens so next-tap navigation opens in 0 ms.
 */
class PredictivePrefetcher(
    private val vault: OfflineGenomeVault,
    private val byteBudgeter: ByteBudgeter,
    private val savingsTracker: DataSavingsTracker? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val recentPrefetches = LinkedHashMap<String, Long>(128, 0.75f, true)

    @Volatile
    private var activeJob: Job? = null

    /**
     * Schedules background prefetching for ranked candidate URLs from the current page.
     * Skips private tabs, non-HTTP(S) links, auth/payment URLs, and already-cached pages.
     */
    fun scheduleCandidates(
        urls: List<String>,
        isPrivate: Boolean,
        isConnected: Boolean,
        mode: BandwidthMode,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (isPrivate || !isConnected || urls.isEmpty()) return
        val maxLinks = if (mode == BandwidthMode.ULTRA_CONSERVATIVE) 1 else MAX_PREFETCH_PER_PAGE

        val filtered = urls
            .asSequence()
            .map { UrlCleaner.cleanNavigationUrl(it) }
            .filter { it.startsWith("https://") || it.startsWith("http://") }
            .filterNot { isSensitivePath(it) }
            .distinct()
            .filter { url ->
                val prev = synchronized(recentPrefetches) { recentPrefetches[url] }
                (prev == null || nowMs - prev > COOLDOWN_MS) && !vault.hasFreshPage(url)
            }
            .take(maxLinks)
            .toList()

        if (filtered.isEmpty()) return

        activeJob?.cancel()
        activeJob = scope.launch {
            for (targetUrl in filtered) {
                if (!inFlight.add(targetUrl)) continue
                try {
                    val granted = byteBudgeter.allocateTokens(
                        nowMs = System.currentTimeMillis(),
                        requestedBytes = PREFETCH_TOKEN_COST_BYTES,
                    )
                    if (granted < MIN_TOKEN_GRANT_BYTES) continue

                    val html = fetchCompactHtml(targetUrl) ?: continue
                    if (vault.putPage(targetUrl, html)) {
                        synchronized(recentPrefetches) {
                            if (recentPrefetches.size >= 128) {
                                val oldest = recentPrefetches.keys.firstOrNull()
                                if (oldest != null) recentPrefetches.remove(oldest)
                            }
                            recentPrefetches[targetUrl] = System.currentTimeMillis()
                        }
                        savingsTracker?.recordSavedBytes(html.length.toLong() / 2L)
                    }
                } finally {
                    inFlight.remove(targetUrl)
                }
            }
        }
    }

    fun cancelPending() {
        activeJob?.cancel()
        activeJob = null
    }

    private fun fetchCompactHtml(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val c = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 6_000
                readTimeout = 8_000
                requestMethod = "GET"
                setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9")
                setRequestProperty("Save-Data", "on")
                setRequestProperty("DNT", "1")
                setRequestProperty("Sec-GPC", "1")
            }
            conn = c
            val code = c.responseCode
            if (code !in 200..299) return null
            val contentType = c.contentType.orEmpty().lowercase()
            if (!contentType.contains("text/html") && !contentType.contains("xhtml")) return null

            val raw = c.inputStream.use { input ->
                val buf = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (total < MAX_PREFETCH_BYTES) {
                    val read = input.read(buf, 0, minOf(buf.size, MAX_PREFETCH_BYTES - total))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
                out.toString(StandardCharsets.UTF_8.name())
            }
            raw.takeIf { it.length >= 256 }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    companion object {
        const val MAX_PREFETCH_PER_PAGE = 3
        private const val MAX_PREFETCH_BYTES = 180 * 1024
        private const val PREFETCH_TOKEN_COST_BYTES = 16L * 1024L
        private const val MIN_TOKEN_GRANT_BYTES = 8L * 1024L
        private const val COOLDOWN_MS = 10L * 60L * 1000L

        private val SENSITIVE_PATH_RE = Regex(
            """/(login|logout|signin|signup|auth|oauth|checkout|pay|payment|billing|account|settings|cart)(\b|/|\?)""",
            RegexOption.IGNORE_CASE,
        )

        internal fun isSensitivePath(url: String): Boolean = SENSITIVE_PATH_RE.containsMatchIn(url)
    }
}
