package com.horizon.browser.core

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin URL cleaner for redirect unwrapping, tracking-parameter stripping,
 * and omnibox input resolution. Zero Android framework dependencies.
 */
object UrlCleaner {

    const val DEFAULT_SEARCH_URL_PREFIX = "https://duckduckgo.com/?q="
    private const val MAX_UNWRAP_HOPS = 3

    private val TRACKING_EXACT_PARAMS = setOf(
        "fbclid",
        "gclid",
        "gclsrc",
        "dclid",
        "gbraid",
        "wbraid",
        "msclkid",
        "yclid",
        "igshid",
        "igsh",
        "twclid",
        "ttclid",
        "li_fat_id",
        "mc_cid",
        "mc_eid",
        "_hsenc",
        "_hsmi",
        "mkt_tok",
        "oly_anon_id",
        "oly_enc_id",
        "rb_clickid",
        "wickedid",
        "xmt",
        "ref_src",
        "ref_url",
        "si",
    )

    private val PROTECTED_PARAMS = setOf(
        "signature",
        "x-amz-signature",
        "x-goog-signature",
        "policy",
        "key-pair-id",
        "code",
        "state",
        "redirect_uri",
        "id_token",
        "access_token",
        "token",
    )

    private val REDIRECT_HOSTS = setOf(
        "l.facebook.com",
        "lm.facebook.com",
        "www.google.com",
        "google.com",
        "www.youtube.com",
        "out.reddit.com",
        "go.skimresources.com",
        "redirect.viglink.com",
        "gplinks.co",
        "ouo.io",
        "try2link.com",
    )

    private val BARE_DOMAIN_REGEX = Regex(
        """^(localhost|(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,})(:\d{1,5})?(/[^\s]*)?$"""
    )

    private val DIRECT_SCHEME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")

    /**
     * Unwraps a single known redirector hop and returns the decoded target URL,
     * or null if the URL is not a supported redirector or has no valid http(s) target.
     */
    fun unwrapRedirect(url: String): String? {
        val trimmed = url.trim()
        val uri = parseUri(trimmed) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in REDIRECT_HOSTS) return null

        val path = uri.rawPath?.lowercase().orEmpty()
        val params = parseQueryParams(uri.rawQuery)

        val candidate = when (host) {
            "l.facebook.com", "lm.facebook.com" -> firstValue(params, "u")
            "www.google.com", "google.com" -> {
                if (path == "/url" || path.startsWith("/url/")) {
                    firstValue(params, "q", "url")
                } else {
                    null
                }
            }
            "www.youtube.com" -> {
                if (path == "/redirect" || path.startsWith("/redirect/")) {
                    firstValue(params, "q")
                } else {
                    null
                }
            }
            "out.reddit.com", "go.skimresources.com" -> firstValue(params, "url")
            "redirect.viglink.com" -> firstValue(params, "u")
            "gplinks.co", "ouo.io", "try2link.com" -> {
                firstValue(params, "url", "u", "link", "target", "dest", "s")
                    ?: params.firstNotNullOfOrNull { (_, value) ->
                        value?.takeIf { isHttpUrl(it) }
                    }
            }
            else -> null
        } ?: return null

        val cleaned = candidate.trim()
        return cleaned.takeIf { isHttpUrl(it) }
    }

    /**
     * Strips known tracking query parameters (`utm_*` and explicit tracker keys)
     * while leaving URLs untouched if they contain protected auth/signed-URL params.
     */
    fun stripTrackingParams(url: String): String {
        val trimmed = url.trim()
        val queryStart = trimmed.indexOf('?')
        if (queryStart < 0) return trimmed

        val fragmentStart = trimmed.indexOf('#', startIndex = queryStart)
        val base = trimmed.substring(0, queryStart)
        val rawQuery = if (fragmentStart >= 0) {
            trimmed.substring(queryStart + 1, fragmentStart)
        } else {
            trimmed.substring(queryStart + 1)
        }
        val fragment = if (fragmentStart >= 0) trimmed.substring(fragmentStart) else ""

        if (rawQuery.isEmpty()) return base + fragment

        val pairs = rawQuery.split('&').filter { it.isNotEmpty() }
        if (pairs.isEmpty()) return base + fragment

        val hasProtected = pairs.any { pair ->
            val key = rawParamKey(pair)
            key in PROTECTED_PARAMS
        }
        if (hasProtected) return trimmed

        val kept = pairs.filterNot { pair ->
            val key = rawParamKey(pair)
            isTrackingParam(key)
        }

        if (kept.size == pairs.size) return trimmed
        return if (kept.isEmpty()) {
            base + fragment
        } else {
            "$base?${kept.joinToString("&")}$fragment"
        }
    }

    /**
     * Iteratively unwraps redirectors (up to 3 hops) and strips tracking parameters.
     */
    fun cleanNavigationUrl(url: String): String {
        var current = url.trim()
        for (hop in 0 until MAX_UNWRAP_HOPS) {
            val unwrapped = unwrapRedirect(current) ?: break
            if (unwrapped == current) break
            current = unwrapped
        }
        return stripTrackingParams(current)
    }

    /**
     * Resolves user omnibox input to a navigable URL:
     * - Direct URLs (`https://...`, `http://...`, `about:...`, etc.) are kept (cleaned for http/https).
     * - Bare domains (`example.com`, `example.com/path`) become `https://...`.
     * - Everything else becomes a DuckDuckGo search query.
     */
    fun resolveInputToUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return DEFAULT_SEARCH_URL_PREFIX.removeSuffix("?q=")

        if (isHttpUrl(trimmed)) {
            return cleanNavigationUrl(trimmed)
        }

        if (DIRECT_SCHEME_REGEX.containsMatchIn(trimmed) && !trimmed.contains(' ')) {
            val scheme = trimmed.substringBefore(':').lowercase()
            if (scheme in setOf("about", "data", "file", "javascript", "blob", "mailto", "tel")) {
                return trimmed
            }
        }

        if (!trimmed.contains(' ') && BARE_DOMAIN_REGEX.matches(trimmed)) {
            return cleanNavigationUrl("https://$trimmed")
        }

        val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
        return "$DEFAULT_SEARCH_URL_PREFIX$encoded"
    }

    private fun isTrackingParam(lowerKey: String): Boolean {
        return lowerKey.startsWith("utm_") || lowerKey in TRACKING_EXACT_PARAMS
    }

    private fun rawParamKey(pair: String): String {
        val eqIdx = pair.indexOf('=')
        val rawKey = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
        return safeDecode(rawKey).lowercase()
    }

    private fun parseQueryParams(rawQuery: String?): List<Pair<String, String?>> {
        if (rawQuery.isNullOrEmpty()) return emptyList()
        return rawQuery.split('&').filter { it.isNotEmpty() }.map { pair ->
            val eqIdx = pair.indexOf('=')
            if (eqIdx >= 0) {
                val k = safeDecode(pair.substring(0, eqIdx)).lowercase()
                val v = safeDecode(pair.substring(eqIdx + 1))
                k to v
            } else {
                safeDecode(pair).lowercase() to null
            }
        }
    }

    private fun firstValue(params: List<Pair<String, String?>>, vararg keys: String): String? {
        for (key in keys) {
            val found = params.firstOrNull { it.first == key && !it.second.isNullOrBlank() }?.second
            if (found != null) return found
        }
        return null
    }

    private fun isHttpUrl(value: String): Boolean {
        return value.startsWith("https://", ignoreCase = true) ||
            value.startsWith("http://", ignoreCase = true)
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
