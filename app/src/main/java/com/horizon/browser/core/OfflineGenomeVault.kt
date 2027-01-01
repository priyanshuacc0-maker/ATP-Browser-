package com.horizon.browser.core

import android.content.Context
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Offline UI Genome & Local Web Asset Vault.
 *
 * Stores GZIP-compressed public page snapshots, immutable framework scripts/styles,
 * and pre-warmed predictive page payloads in [LocalCasStore] so repeat visits and
 * predicted next-tap navigations open in 0 ms with zero cellular bytes.
 */
class OfflineGenomeVault(
    private val casStore: LocalCasStore,
) {
    constructor(context: Context) : this(LocalCasStore(context))

    data class CachedPage(
        val url: String,
        val html: String,
        val savedAtMs: Long,
        val byteSize: Int,
    )

    /**
     * Compresses and stores an HTML snapshot keyed by normalized URL SHA-256 hash.
     */
    fun putPage(url: String, html: String, savedAtMs: Long = System.currentTimeMillis()): Boolean {
        if (url.isBlank() || html.length < 128 || html.length > MAX_PAGE_CHARS) return false
        val normalized = UrlCleaner.cleanNavigationUrl(url)
        if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) return false

        val payload = buildString(html.length + 256) {
            append(MAGIC_HEADER)
            append('\n')
            append(savedAtMs)
            append('\n')
            append(normalized)
            append('\n')
            append(html)
        }
        val gz = gzip(payload.toByteArray(StandardCharsets.UTF_8))
        val digest = casStore.put(gz)
        synchronized(urlToDigest) {
            if (urlToDigest.size >= MAX_INDEX_ENTRIES) {
                val oldest = urlToDigest.keys.firstOrNull()
                if (oldest != null) urlToDigest.remove(oldest)
            }
            urlToDigest[urlKey(normalized)] = digest
        }
        return true
    }

    /**
     * Retrieves a cached page snapshot if present and within [maxAgeMs].
     */
    fun getPage(
        url: String,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): CachedPage? {
        val normalized = UrlCleaner.cleanNavigationUrl(url)
        val digest = synchronized(urlToDigest) { urlToDigest[urlKey(normalized)] } ?: return null
        val gz = casStore.get(digest) ?: return null
        val raw = runCatching { gunzip(gz).toString(StandardCharsets.UTF_8) }.getOrNull() ?: return null
        val firstNl = raw.indexOf('\n')
        if (firstNl <= 0 || raw.substring(0, firstNl) != MAGIC_HEADER) return null
        val secondNl = raw.indexOf('\n', firstNl + 1)
        val thirdNl = if (secondNl > 0) raw.indexOf('\n', secondNl + 1) else -1
        if (secondNl <= 0 || thirdNl <= 0) return null

        val savedAt = raw.substring(firstNl + 1, secondNl).toLongOrNull() ?: return null
        if (maxAgeMs > 0L && nowMs - savedAt > maxAgeMs) return null
        val storedUrl = raw.substring(secondNl + 1, thirdNl)
        val html = raw.substring(thirdNl + 1)
        return CachedPage(
            url = storedUrl,
            html = html,
            savedAtMs = savedAt,
            byteSize = gz.size,
        )
    }

    fun hasFreshPage(
        url: String,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean =
        getPage(url, maxAgeMs, nowMs) != null

    fun cachedCount(): Int = synchronized(urlToDigest) { urlToDigest.size }

    private fun urlKey(normalizedUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalizedUrl.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAGIC_HEADER = "HORIZON_GENOME_V1"
        private const val MAX_PAGE_CHARS = 1_500_000
        private const val MAX_INDEX_ENTRIES = 512
        const val DEFAULT_MAX_AGE_MS = 24L * 60L * 60L * 1000L

        private val urlToDigest = LinkedHashMap<String, String>(128, 0.75f, true)

        private fun gzip(data: ByteArray): ByteArray {
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { it.write(data) }
            return baos.toByteArray()
        }

        private fun gunzip(data: ByteArray): ByteArray {
            return GZIPInputStream(data.inputStream()).use { it.readBytes() }
        }
    }
}
