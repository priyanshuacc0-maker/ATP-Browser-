package com.horizon.browser.core

/**
 * Pure Kotlin exact + subdomain host blocker for heavy telemetry, session-replay,
 * and ad networks, with explicit protection for anti-bot, auth, and payment domains.
 * Zero Android framework dependencies.
 */
object FilterRules {

    private val PROTECTED_HOSTS = setOf(
        // Anti-bot & CAPTCHA
        "challenges.cloudflare.com",
        "hcaptcha.com",
        "recaptcha.net",
        "arkoselabs.com",
        "funcaptcha.com",
        "perimeterx.net",
        "datadome.co",
        // Authentication & identity
        "accounts.google.com",
        "oauth2.googleapis.com",
        "login.microsoftonline.com",
        "login.live.com",
        "appleid.apple.com",
        "auth0.com",
        "okta.com",
        "clerk.com",
        "cognito-idp.amazonaws.com",
        // Payments & banking
        "stripe.com",
        "js.stripe.com",
        "checkout.stripe.com",
        "paypal.com",
        "paypalobjects.com",
        "braintreegateway.com",
        "adyen.com",
        "razorpay.com",
        "checkout.razorpay.com",
        "squareupsandbox.com",
        "squareup.com",
        "payu.in",
        "cashfree.com",
        "paytm.com",
        "securegw.paytm.in",
    )

    private val BLOCKED_HOSTS = setOf(
        // Ad networks & exchanges
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "amazon-adsystem.com",
        "criteo.com",
        "criteo.net",
        "taboola.com",
        "outbrain.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "adnxs.com",
        "adsrvr.org",
        "moatads.com",
        "scorecardresearch.com",
        "quantserve.com",
        "quantcount.com",
        "ads-twitter.com",
        "ad.doubleclick.net",
        // Analytics & telemetry
        "google-analytics.com",
        "analytics.google.com",
        "googletagmanager.com",
        "connect.facebook.net",
        "analytics.tiktok.com",
        "snap.licdn.com",
        "px.ads.linkedin.com",
        "bat.bing.com",
        "mixpanel.com",
        "amplitude.com",
        "segment.io",
        "segment.com",
        "heapanalytics.com",
        "newrelic.com",
        "nr-data.net",
        "browser-intake-datadoghq.com",
        "omtrdc.net",
        "demdex.net",
        // Session replay
        "hotjar.com",
        "hotjar.io",
        "fullstory.com",
        "logrocket.com",
        "logrocket.io",
        "smartlook.com",
        "clarity.ms",
        "mouseflow.com",
        "luckyorange.com",
        "inspectlet.com",
        "crazyegg.com",
    )

    /**
     * Returns true if [host] (exact match or subdomain) belongs to a protected
     * anti-bot, authentication, or payment domain that must never be blocked.
     */
    fun isProtected(host: String): Boolean {
        val normalized = normalizeHost(host) ?: return false
        return matchesAny(normalized, PROTECTED_HOSTS)
    }

    /**
     * Returns true if [host] (exact match or subdomain) matches a blocked
     * telemetry, session-replay, or ad domain and is not protected.
     */
    fun isBlocked(host: String): Boolean {
        val normalized = normalizeHost(host) ?: return false
        if (matchesAny(normalized, PROTECTED_HOSTS)) return false
        return matchesAny(normalized, BLOCKED_HOSTS)
    }

    private fun normalizeHost(host: String): String? {
        var cleaned = host.trim().lowercase()
        if (cleaned.isEmpty()) return null
        val portIdx = cleaned.indexOf(':')
        if (portIdx >= 0) {
            cleaned = cleaned.substring(0, portIdx)
        }
        cleaned = cleaned.trim('.')
        return cleaned.ifEmpty { null }
    }

    private fun matchesAny(host: String, domainSet: Set<String>): Boolean {
        var current = host
        while (true) {
            if (current in domainSet) return true
            val dotIdx = current.indexOf('.')
            if (dotIdx < 0 || dotIdx == current.lastIndex) return false
            current = current.substring(dotIdx + 1)
        }
    }
}
