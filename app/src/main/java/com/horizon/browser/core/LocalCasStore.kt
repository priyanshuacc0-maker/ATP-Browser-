package com.horizon.browser.core

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Android SHA-256 Content-Addressed Storage (`filesDir/cas/sha256/<prefix>/<hash>`)
 * for public immutable assets with disk quota enforcement and atomic temp-file writes.
 */
class LocalCasStore(
    private val casRootDir: File,
    val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    constructor(
        context: Context,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ) : this(File(context.filesDir, CAS_RELATIVE_PATH), maxBytes)

    private val lock = ReentrantReadWriteLock()

    init {
        require(maxBytes > 0L) { "maxBytes must be positive" }
        if (!casRootDir.exists()) {
            casRootDir.mkdirs()
        }
    }

    /**
     * Reads cached bytes for the given SHA-256 hex digest, or returns null if absent/invalid.
     * Updates the file modification timestamp on hit for LRU eviction ordering.
     */
    fun get(sha256: String): ByteArray? {
        val target = resolveSafeFile(sha256) ?: return null
        return lock.read {
            if (!target.isFile) return@read null
            target.setLastModified(System.currentTimeMillis())
            try {
                target.readBytes()
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Stores [bytes] under its SHA-256 digest using an atomic temp-file write.
     * Triggers [prune] when total usage exceeds [maxBytes].
     *
     * @return lowercase 64-character SHA-256 hex digest.
     */
    fun put(bytes: ByteArray): String {
        val hash = sha256Hex(bytes)
        val target = resolveSafeFile(hash)
            ?: throw IllegalStateException("Failed to resolve CAS path for digest $hash")

        lock.write {
            if (target.isFile && target.length() == bytes.size.toLong()) {
                target.setLastModified(System.currentTimeMillis())
                return hash
            }

            val parent = target.parentFile ?: throw IllegalStateException("CAS shard directory missing")
            if (!parent.exists() && !parent.mkdirs()) {
                throw IllegalStateException("Unable to create CAS shard directory: ${parent.absolutePath}")
            }

            val tempFile = File.createTempFile(".cas-", ".tmp", parent)
            try {
                FileOutputStream(tempFile).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    fos.fd.sync()
                }
                if (target.exists()) {
                    target.delete()
                }
                if (!tempFile.renameTo(target)) {
                    tempFile.copyTo(target, overwrite = true)
                    tempFile.delete()
                }
                target.setLastModified(System.currentTimeMillis())
            } catch (e: Exception) {
                tempFile.delete()
                throw e
            }

            pruneUnlocked()
        }

        return hash
    }

    /**
     * Evicts least-recently-used entries until total disk usage is at or below [maxBytes].
     *
     * @return total number of bytes freed.
     */
    fun prune(): Long = lock.write { pruneUnlocked() }

    /**
     * Removes all cached entries and empty shard directories.
     */
    fun clear() {
        lock.write {
            casRootDir.deleteRecursively()
            casRootDir.mkdirs()
        }
    }

    /**
     * Returns the current total size in bytes of stored CAS objects.
     */
    fun totalSizeBytes(): Long = lock.read {
        collectEntryFiles().sumOf { it.length() }
    }

    private fun pruneUnlocked(): Long {
        val files = collectEntryFiles()
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return 0L

        var freed = 0L
        val sortedByLru = files.sortedBy { it.lastModified() }
        for (file in sortedByLru) {
            if (total <= maxBytes) break
            val size = file.length()
            if (file.delete()) {
                total -= size
                freed += size
                val parent = file.parentFile
                if (parent != null && parent != casRootDir && parent.list()?.isEmpty() == true) {
                    parent.delete()
                }
            }
        }
        return freed
    }

    private fun collectEntryFiles(): List<File> {
        if (!casRootDir.exists()) return emptyList()
        val result = ArrayList<File>()
        casRootDir.listFiles()?.forEach { shard ->
            if (shard.isDirectory) {
                shard.listFiles()?.forEach { entry ->
                    if (entry.isFile && !entry.name.endsWith(".tmp")) {
                        result.add(entry)
                    }
                }
            }
        }
        return result
    }

    private fun resolveSafeFile(sha256: String): File? {
        val normalized = sha256.trim().lowercase()
        if (!SHA256_HEX_REGEX.matches(normalized)) return null
        val prefix = normalized.substring(0, 2)
        return File(File(casRootDir, prefix), normalized)
    }

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 256L * 1024L * 1024L
        const val CAS_RELATIVE_PATH: String = "cas/sha256"
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val chars = CharArray(digest.size * 2)
            val hex = "0123456789abcdef"
            for (i in digest.indices) {
                val b = digest[i].toInt() and 0xFF
                chars[i * 2] = hex[b ushr 4]
                chars[i * 2 + 1] = hex[b and 0x0F]
            }
            return String(chars)
        }
    }
}
