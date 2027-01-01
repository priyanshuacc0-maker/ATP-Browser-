package com.horizon.browser.core

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin image CDN URL rewriter supporting bandwidth-aware resizing across 8 CDNs.
 * Zero Android framework dependencies.
 */
object CdnRewriter {

    private val SKIP_PATTERN = Regex(
        """(logo|icon|chart|diagram|captcha|screenshot|svg|avatar)""",
        RegexOption.IGNORE_CASE,
    )

    private val CLOUDINARY_UPLOAD_REGEX = Regex("""(/image/upload/)([^/]+/)?(.+)""")
    private val CLOUDINARY_TRANSFORM_TOKEN_REGEX = Regex("""^[a-z]{1,3}_[^/]+(?:,[a-z]{1,3}_[^/]+)*$""")
    private val CLOUDFLARE_CGI_REGEX = Regex("""(/cdn-cgi/image/)([^/]+)(/.+)""")
    private val YOUTUBE_THUMB_REGEX = Regex("""/(maxresdefault|sddefault|hqdefault|mqdefault)\.jpg$""", RegexOption.IGNORE_CASE)
    private val WIKIMEDIA_PX_REGEX = Regex("""/(\d+)px-""")

    /**
     * Rewrites supported CDN image URLs to constrain width and quality.
     * Returns the original URL unchanged if `maxWidth <= 0`, non-HTTP(S), or skipped by heuristic.
     */
    fun rewriteImageUrl(url: String, maxWidth: Int, quality: Int): String {
        if (maxWidth <= 0) return url
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return url
        }
        if (SKIP_PATTERN.containsMatchIn(trimmed)) return url

        val safeQuality = quality.coerceIn(1, 100)
        val uri = parseUri(trimmed) ?: return url
        val host = uri.host?.lowercase() ?: return url
        val path = uri.rawPath.orEmpty()

        // 1. Cloudflare Image Resizing (/cdn-cgi/image/<options>/<url>)
        if (path.contains("/cdn-cgi/image/")) {
            return rewriteCloudflare(trimmed, path, maxWidth, safeQuality)
        }

        // 2. Cloudinary
        if (host.endsWith("res.cloudinary.com") || path.contains("/image/upload/")) {
            return rewriteCloudinary(trimmed, uri, maxWidth, safeQuality)
        }

        // 3. YouTube thumbnails
        if (host == "i.ytimg.com" || host == "img.youtube.com") {
            return rewriteYouTube(trimmed, path, maxWidth)
        }

        // 4. Wikimedia Commons
        if (host == "upload.wikimedia.org") {
            return rewriteWikimedia(trimmed, maxWidth)
        }

        // 5. Unsplash (preserve ixid)
        if (host == "images.unsplash.com") {
            return updateQueryParams(
                trimmed,
                linkedMapOf(
                    "w" to maxWidth.toString(),
                    "q" to safeQuality.toString(),
                    "auto" to "format",
                    "fit" to "max",
                ),
            )
        }

        // 6. Imgix
        if (host.endsWith(".imgix.net") || uri.rawQuery.orEmpty().contains("ixlib=")) {
            return updateQueryParams(
                trimmed,
                linkedMapOf(
                    "w" to maxWidth.toString(),
                    "q" to safeQuality.toString(),
                    "auto" to "format,compress",
                    "fit" to "max",
                ),
            )
        }

        // 7. Shopify
        if (host == "cdn.shopify.com" || host.endsWith(".myshopify.com") || path.contains("/cdn/shop/")) {
            return updateQueryParams(
                trimmed,
                linkedMapOf(
                    "width" to maxWidth.toString(),
                ),
            )
        }

        // 8. Fastly IO
        if (host.endsWith(".fastly.net") || uri.rawQuery.orEmpty().contains("auto=webp")) {
            return updateQueryParams(
                trimmed,
                linkedMapOf(
                    "width" to maxWidth.toString(),
                    "quality" to safeQuality.toString(),
                    "auto" to "webp",
                ),
            )
        }

        return url
    }

    private fun rewriteCloudinary(
        original: String,
        uri: URI,
        maxWidth: Int,
        quality: Int,
    ): String {
        val rawPath = uri.rawPath ?: return original
        val match = CLOUDINARY_UPLOAD_REGEX.find(rawPath) ?: return original
        val prefix = match.groupValues[1]
        val maybeTransform = match.groupValues[2]
        val rest = match.groupValues[3]

        val transformSegment = "f_auto,q_$quality,w_$maxWidth,c_limit"
        val newPath = if (maybeTransform.isNotEmpty()) {
            val token = maybeTransform.removeSuffix("/")
            if (CLOUDINARY_TRANSFORM_TOKEN_REGEX.matches(token)) {
                val filtered = token.split(',').filterNot {
                    it.startsWith("w_") || it.startsWith("q_") || it.startsWith("f_") || it.startsWith("c_")
                }
                val combined = (listOf(transformSegment) + filtered).joinToString(",")
                rawPath.substring(0, match.range.first) + "$prefix$combined/$rest"
            } else {
                rawPath.substring(0, match.range.first) + "$prefix$transformSegment/$maybeTransform$rest"
            }
        } else {
            rawPath.substring(0, match.range.first) + "$prefix$transformSegment/$rest"
        }

        return rebuildWithPath(original, newPath)
    }

    private fun rewriteCloudflare(
        original: String,
        rawPath: String,
        maxWidth: Int,
        quality: Int,
    ): String {
        val match = CLOUDFLARE_CGI_REGEX.find(rawPath) ?: return original
        val prefix = match.groupValues[1]
        val rawOptions = match.groupValues[2]
        val target = match.groupValues[3]

        val optionMap = LinkedHashMap<String, String>()
        rawOptions.split(',').filter { it.isNotBlank() }.forEach { token ->
            val eqIdx = token.indexOf('=')
            if (eqIdx > 0) {
                optionMap[token.substring(0, eqIdx).lowercase()] = token.substring(eqIdx + 1)
            } else {
                optionMap[token.lowercase()] = ""
            }
        }
        optionMap["width"] = maxWidth.toString()
        optionMap["quality"] = quality.toString()
        optionMap["format"] = "auto"

        val rebuiltOptions = optionMap.entries.joinToString(",") { (k, v) ->
            if (v.isEmpty()) k else "$k=$v"
        }
        val newPath = rawPath.substring(0, match.range.first) + "$prefix$rebuiltOptions$target"
        return rebuildWithPath(original, newPath)
    }

    private fun rewriteYouTube(original: String, rawPath: String, maxWidth: Int): String {
        val match = YOUTUBE_THUMB_REGEX.find(rawPath) ?: return original
        val replacement = when {
            maxWidth <= 360 -> "/mqdefault.jpg"
            maxWidth <= 480 -> "/hqdefault.jpg"
            else -> return original
        }
        val newPath = rawPath.replaceRange(match.range, replacement)
        return rebuildWithPath(original, newPath)
    }

    private fun rewriteWikimedia(original: String, maxWidth: Int): String {
        val match = WIKIMEDIA_PX_REGEX.find(original) ?: return original
        val existingWidth = match.groupValues[1].toIntOrNull() ?: return original
        if (existingWidth <= maxWidth) return original
        return original.replaceRange(match.range, "/${maxWidth}px-")
    }

    private fun rebuildWithPath(original: String, newPath: String): String {
        val schemeEnd = original.indexOf("://")
        if (schemeEnd < 0) return original
        val pathStart = original.indexOf('/', startIndex = schemeEnd + 3)
        if (pathStart < 0) return original
        val queryStart = original.indexOf('?', startIndex = pathStart)
        val fragmentStart = original.indexOf('#', startIndex = pathStart)
        val suffixStart = listOf(queryStart, fragmentStart).filter { it >= 0 }.minOrNull() ?: original.length
        return original.substring(0, pathStart) + newPath + original.substring(suffixStart)
    }

    private fun updateQueryParams(url: String, updates: LinkedHashMap<String, String>): String {
        val queryStart = url.indexOf('?')
        val fragmentStart = url.indexOf('#', startIndex = if (queryStart >= 0) queryStart else 0)
        val base = when {
            queryStart >= 0 -> url.substring(0, queryStart)
            fragmentStart >= 0 -> url.substring(0, fragmentStart)
            else -> url
        }
        val rawQuery = when {
            queryStart < 0 -> ""
            fragmentStart >= 0 -> url.substring(queryStart + 1, fragmentStart)
            else -> url.substring(queryStart + 1)
        }
        val fragment = if (fragmentStart >= 0) url.substring(fragmentStart) else ""

        val params = LinkedHashMap<String, String?>()
        if (rawQuery.isNotEmpty()) {
            for (pair in rawQuery.split('&')) {
                if (pair.isEmpty()) continue
                val eqIdx = pair.indexOf('=')
                if (eqIdx >= 0) {
                    val key = safeDecode(pair.substring(0, eqIdx))
                    val value = pair.substring(eqIdx + 1)
                    params[key] = value
                } else {
                    params[safeDecode(pair)] = null
                }
            }
        }

        for ((key, value) in updates) {
            params[key] = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
        }

        val queryString = params.entries.joinToString("&") { (k, v) ->
            val encodedKey = URLEncoder.encode(k, StandardCharsets.UTF_8.name())
            if (v == null) encodedKey else "$encodedKey=$v"
        }
        return "$base?$queryString$fragment"
    }

    private fun parseUri(url: String): URI? {
        return try {
            URI(url)
        } catch (_: Exception) {
            null
        }
    }

    private fun safeDecode(value: String): String {
        return try {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
    }
}
