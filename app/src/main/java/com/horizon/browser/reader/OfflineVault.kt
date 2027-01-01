package com.horizon.browser.reader

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale

/**
 * Content-addressed offline article & page snapshot store under
 * `context.filesDir/offline_vault/`.
 *
 * Each [ReaderArticle] is stored as `<sha256(normalizedUrl)>.json`, indexed by an
 * `index.json` manifest. All writes use atomic temp-file replacement, and all reads
 * are strictly local (zero network usage).
 */
class OfflineVault(private val vaultDir: File) {

    constructor(context: Context) : this(File(context.filesDir, VAULT_DIR_NAME))

    private val indexFile: File
        get() = File(vaultDir, INDEX_FILE_NAME)

    @Synchronized
    fun save(article: ReaderArticle) {
        ensureDirectory()
        val normalizedUrl = normalizeUrl(article.url)
        val key = sha256Hex(normalizedUrl)
        val snapshotFile = snapshotFileForKey(key)

        val payload = article.toJsonString().toByteArray(StandardCharsets.UTF_8)
        writeAtomically(snapshotFile, payload)

        val entries = readIndexEntries().filterNot { it.key == key }.toMutableList()
        entries.add(
            IndexEntry(
                key = key,
                url = normalizedUrl,
                title = article.title,
                byline = article.byline,
                savedAtMs = article.savedAtMs,
                sizeBytes = payload.size.toLong()
            )
        )
        entries.sortByDescending { it.savedAtMs }
        writeIndexEntries(entries)
    }

    @Synchronized
    fun list(): List<ReaderArticle> {
        if (!vaultDir.exists()) return emptyList()
        val entries = readIndexEntries().sortedByDescending { it.savedAtMs }
        if (entries.isEmpty()) return emptyList()

        return entries.mapNotNull { entry ->
            val file = snapshotFileForKey(entry.key)
            if (!file.isFile) return@mapNotNull null
            readArticleFile(file)
        }
    }

    @Synchronized
    fun load(url: String): ReaderArticle? {
        if (url.isBlank() || !vaultDir.exists()) return null
        val key = sha256Hex(normalizeUrl(url))
        val file = snapshotFileForKey(key)
        if (!file.isFile) return null
        return readArticleFile(file)
    }

    @Synchronized
    fun delete(url: String) {
        if (url.isBlank() || !vaultDir.exists()) return
        val key = sha256Hex(normalizeUrl(url))
        val file = snapshotFileForKey(key)
        if (file.exists()) {
            file.delete()
        }

        val current = readIndexEntries()
        val updated = current.filterNot { it.key == key }
        if (updated.size != current.size) {
            writeIndexEntries(updated)
        }
    }

    @Synchronized
    fun totalBytes(): Long {
        if (!vaultDir.exists()) return 0L
        return vaultDir.listFiles()
            ?.filter { it.isFile }
            ?.sumOf { it.length() }
            ?: 0L
    }

    private fun ensureDirectory() {
        if (!vaultDir.exists() && !vaultDir.mkdirs()) {
            throw IOException("Failed to create offline vault directory: ${vaultDir.absolutePath}")
        }
    }

    private fun snapshotFileForKey(key: String): File = File(vaultDir, "$key.json")

    private fun readArticleFile(file: File): ReaderArticle? = try {
        val raw = file.readText(StandardCharsets.UTF_8)
        ReaderArticle.fromJsonString(raw)
    } catch (_: IOException) {
        null
    }

    private fun readIndexEntries(): List<IndexEntry> {
        if (!indexFile.isFile) return emptyList()
        return try {
            val root = JSONObject(indexFile.readText(StandardCharsets.UTF_8))
            val arr = root.optJSONArray(KEY_ENTRIES) ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val key = obj.optString(KEY_HASH, "")
                    if (key.isBlank()) continue
                    add(
                        IndexEntry(
                            key = key,
                            url = obj.optString(KEY_URL, ""),
                            title = obj.optString(KEY_TITLE, ""),
                            byline = obj.optString(KEY_BYLINE, ""),
                            savedAtMs = obj.optLong(KEY_SAVED_AT_MS, 0L),
                            sizeBytes = obj.optLong(KEY_SIZE_BYTES, 0L)
                        )
                    )
                }
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: JSONException) {
            emptyList()
        }
    }

    private fun writeIndexEntries(entries: List<IndexEntry>) {
        val root = JSONObject().apply {
            put(KEY_VERSION, INDEX_VERSION)
            put(KEY_ENTRIES, JSONArray().apply {
                entries.forEach { entry ->
                    put(JSONObject().apply {
                        put(KEY_HASH, entry.key)
                        put(KEY_URL, entry.url)
                        put(KEY_TITLE, entry.title)
                        put(KEY_BYLINE, entry.byline)
                        put(KEY_SAVED_AT_MS, entry.savedAtMs)
                        put(KEY_SIZE_BYTES, entry.sizeBytes)
                    })
                }
            })
        }
        writeAtomically(indexFile, root.toString().toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        ensureDirectory()
        val tempFile = File(vaultDir, "${target.name}.tmp")
        try {
            tempFile.writeBytes(bytes)
            try {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (e: IOException) {
            if (tempFile.exists()) {
                tempFile.delete()
            }
            throw e
        }
    }

    private data class IndexEntry(
        val key: String,
        val url: String,
        val title: String,
        val byline: String,
        val savedAtMs: Long,
        val sizeBytes: Long
    )

    companion object {
        const val VAULT_DIR_NAME = "offline_vault"
        private const val INDEX_FILE_NAME = "index.json"
        private const val INDEX_VERSION = 1

        private const val KEY_VERSION = "version"
        private const val KEY_ENTRIES = "entries"
        private const val KEY_HASH = "key"
        private const val KEY_URL = "url"
        private const val KEY_TITLE = "title"
        private const val KEY_BYLINE = "byline"
        private const val KEY_SAVED_AT_MS = "savedAtMs"
        private const val KEY_SIZE_BYTES = "sizeBytes"

        internal fun normalizeUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            return try {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return trimmed
                val host = uri.host?.lowercase(Locale.ROOT) ?: return trimmed
                val defaultPort = (scheme == "http" && uri.port == 80) ||
                    (scheme == "https" && uri.port == 443)
                val port = if (uri.port == -1 || defaultPort) -1 else uri.port

                val rawPath = uri.path.orEmpty()
                val path = when {
                    rawPath.isEmpty() -> "/"
                    rawPath.length > 1 && rawPath.endsWith("/") -> rawPath.trimEnd('/')
                    else -> rawPath
                }

                URI(
                    scheme,
                    uri.userInfo,
                    host,
                    port,
                    path,
                    uri.query,
                    null // Strip fragment for content addressing.
                ).toASCIIString()
            } catch (_: Exception) {
                trimmed
            }
        }

        internal fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(StandardCharsets.UTF_8))
            val hex = StringBuilder(digest.size * 2)
            for (byte in digest) {
                hex.append(String.format(Locale.ROOT, "%02x", byte))
            }
            return hex.toString()
        }
    }
}
