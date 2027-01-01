package com.horizon.browser.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRulesTest {

    @Test
    fun `blocks exact telemetry ad and session-replay hosts`() {
        val blockedHosts = listOf(
            "doubleclick.net",
            "googlesyndication.com",
            "google-analytics.com",
            "googletagmanager.com",
            "connect.facebook.net",
            "mixpanel.com",
            "amplitude.com",
            "hotjar.com",
            "fullstory.com",
            "logrocket.io",
            "clarity.ms",
        )

        for (host in blockedHosts) {
            assertTrue("Expected $host to be blocked", FilterRules.isBlocked(host))
            assertFalse("Expected $host not to be protected", FilterRules.isProtected(host))
        }
    }

    @Test
    fun `blocks subdomains and normalizes case ports and trailing dots`() {
        assertTrue(FilterRules.isBlocked("stats.g.doubleclick.net"))
        assertTrue(FilterRules.isBlocked("ssl.google-analytics.com"))
        assertTrue(FilterRules.isBlocked("STATIC.HOTJAR.COM:443."))
        assertTrue(FilterRules.isBlocked("  eu.mixpanel.com.  "))
        assertTrue(FilterRules.isBlocked("rs.fullstory.com"))
    }

    @Test
    fun `never blocks protected anti-bot auth and payment domains or subdomains`() {
        val protectedHosts = listOf(
            // Anti-bot / CAPTCHA
            "challenges.cloudflare.com",
            "hcaptcha.com",
            "newassets.hcaptcha.com",
            "recaptcha.net",
            "www.recaptcha.net",
            "arkoselabs.com",
            "datadome.co",
            // Auth / identity
            "accounts.google.com",
            "oauth2.googleapis.com",
            "login.microsoftonline.com",
            "appleid.apple.com",
            "auth0.com",
            "tenant.auth0.com",
            "okta.com",
            // Payments
            "stripe.com",
            "js.stripe.com",
            "checkout.stripe.com",
            "paypal.com",
            "www.paypal.com",
            "adyen.com",
            "razorpay.com",
            "checkout.razorpay.com",
            "paytm.com",
            "securegw.paytm.in",
        )

        for (host in protectedHosts) {
            assertTrue("Expected $host to be protected", FilterRules.isProtected(host))
            assertFalse("Expected $host NOT to be blocked", FilterRules.isBlocked(host))
        }
    }

    @Test
    fun `allows normal content domains and ignores blank input`() {
        assertFalse(FilterRules.isBlocked("wikipedia.org"))
        assertFalse(FilterRules.isProtected("wikipedia.org"))
        assertFalse(FilterRules.isBlocked("notdoubleclick.net"))
        assertFalse(FilterRules.isBlocked(""))
        assertFalse(FilterRules.isBlocked("   "))
        assertFalse(FilterRules.isBlocked("..."))
        assertFalse(FilterRules.isProtected(""))
    }
}
