package com.horizon.browser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class UrlCleanerTest {

    @Test
    fun `unwrapRedirect decodes single hop facebook and google redirects`() {
        val target = "https://example.com/article?page=2"
        val encodedTarget = encode(target)

        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://l.facebook.com/l.php?u=$encodedTarget&h=abc"),
        )
        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://lm.facebook.com/l.php?u=$encodedTarget"),
        )
        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://www.google.com/url?q=$encodedTarget&sa=D"),
        )
        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://google.com/url?url=$encodedTarget"),
        )
    }

    @Test
    fun `unwrapRedirect supports youtube reddit skimresources viglink and shorteners`() {
        val target = "https://example.org/docs"
        val encodedTarget = encode(target)

        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://www.youtube.com/redirect?q=$encodedTarget"),
        )
        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://out.reddit.com/t3_abc?url=$encodedTarget"),
        )
        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://go.skimresources.com?url=$encodedTarget"),
        )
        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://redirect.viglink.com?u=$encodedTarget"),
        )
        assertEquals(
            target,
            UrlCleaner.unwrapRedirect("https://gplinks.co/go?dest=$encodedTarget"),
        )
    }

    @Test
    fun `unwrapRedirect returns null for non-redirectors and non-http targets`() {
        assertNull(UrlCleaner.unwrapRedirect("https://example.com/?url=https%3A%2F%2Fother.com"))
        assertNull(UrlCleaner.unwrapRedirect("https://www.google.com/search?q=horizon"))
        assertNull(UrlCleaner.unwrapRedirect("https://l.facebook.com/l.php?u=${encode("javascript:alert(1)")}"))
    }

    @Test
    fun `cleanNavigationUrl unwraps multi-hop redirect chain and strips trackers`() {
        val target = "https://news.example.com/story?id=42&utm_source=fb&fbclid=xyz123#comments"
        val googleHop = "https://www.google.com/url?q=${encode(target)}&sa=U"
        val facebookHop = "https://l.facebook.com/l.php?u=${encode(googleHop)}&h=AT0"

        val cleaned = UrlCleaner.cleanNavigationUrl(facebookHop)

        assertEquals("https://news.example.com/story?id=42#comments", cleaned)
    }

    @Test
    fun `cleanNavigationUrl caps unwrap depth at three hops`() {
        val finalTarget = "https://final.example.com/ok"
        val hop1 = "https://www.google.com/url?q=${encode(finalTarget)}"
        val hop2 = "https://l.facebook.com/l.php?u=${encode(hop1)}"
        val hop3 = "https://out.reddit.com/?url=${encode(hop2)}"
        val hop4 = "https://redirect.viglink.com/?u=${encode(hop3)}"

        // 3 hops unwrap hop4 -> hop3 -> hop2 -> hop1, leaving hop1
        assertEquals(hop1, UrlCleaner.cleanNavigationUrl(hop4))
        // 3 hops fully reach finalTarget when starting from hop3
        assertEquals(finalTarget, UrlCleaner.cleanNavigationUrl(hop3))
    }

    @Test
    fun `stripTrackingParams removes all 32 known tracking params while keeping content params`() {
        val trackingParams = listOf(
            "utm_source=newsletter",
            "utm_medium=email",
            "utm_campaign=launch",
            "utm_term=browser",
            "utm_content=cta",
            "utm_id=2027",
            "fbclid=fb1",
            "gclid=gc1",
            "gclsrc=aw.ds",
            "dclid=dc1",
            "gbraid=gb1",
            "wbraid=wb1",
            "msclkid=ms1",
            "yclid=yc1",
            "igshid=ig1",
            "igsh=ig2",
            "twclid=tw1",
            "ttclid=tt1",
            "li_fat_id=li1",
            "mc_cid=mc1",
            "mc_eid=mc2",
            "_hsenc=hs1",
            "_hsmi=hs2",
            "mkt_tok=mk1",
            "oly_anon_id=ol1",
            "oly_enc_id=ol2",
            "rb_clickid=rb1",
            "wickedid=wk1",
            "xmt=xm1",
            "ref_src=twsrc",
            "ref_url=https://t.co/x",
            "si=ytshare",
        )
        assertEquals(32, trackingParams.size)

        val url = "https://example.com/item?id=99&${trackingParams.joinToString("&")}&sort=asc#details"
        val cleaned = UrlCleaner.stripTrackingParams(url)

        assertEquals("https://example.com/item?id=99&sort=asc#details", cleaned)
        assertFalse(cleaned.contains("utm_"))
        assertFalse(cleaned.contains("fbclid"))
        assertFalse(cleaned.contains("gclid"))
    }

    @Test
    fun `stripTrackingParams removes query separator when only tracking params remain`() {
        val url = "https://example.com/page?utm_source=social&fbclid=abc#top"
        assertEquals("https://example.com/page#top", UrlCleaner.stripTrackingParams(url))
    }

    @Test
    fun `stripTrackingParams preserves auth and signed URLs untouched`() {
        val signedUrls = listOf(
            "https://s3.amazonaws.com/bucket/file.pdf?X-Amz-Signature=deadbeef&utm_source=share",
            "https://cdn.example.com/asset.png?signature=sig123&fbclid=abc",
            "https://storage.googleapis.com/b/o?x-goog-signature=abc&gclid=123",
            "https://accounts.example.com/callback?code=xyz&state=st1&utm_campaign=login",
            "https://app.example.com/auth?id_token=tok&utm_medium=web",
            "https://app.example.com/reset?token=abc123&utm_source=email",
            "https://cdn.example.com/private?Policy=eyJ&Key-Pair-Id=K1&fbclid=99",
        )

        for (signed in signedUrls) {
            assertEquals("Expected protected URL to be preserved: $signed", signed, UrlCleaner.stripTrackingParams(signed))
        }
    }

    @Test
    fun `resolveInputToUrl resolves bare domains and cleans direct URLs`() {
        assertEquals("https://example.com", UrlCleaner.resolveInputToUrl("example.com"))
        assertEquals(
            "https://sub.example.co.uk/path/page",
            UrlCleaner.resolveInputToUrl("sub.example.co.uk/path/page?utm_source=test"),
        )
        assertEquals("https://localhost:8080/api", UrlCleaner.resolveInputToUrl("localhost:8080/api"))
        assertEquals(
            "https://example.com/clean",
            UrlCleaner.resolveInputToUrl("https://example.com/clean?fbclid=dropme"),
        )
        assertEquals("about:blank", UrlCleaner.resolveInputToUrl("about:blank"))
        assertEquals("mailto:test@example.com", UrlCleaner.resolveInputToUrl("mailto:test@example.com"))
    }

    @Test
    fun `resolveInputToUrl falls back to DuckDuckGo search for queries`() {
        val query = "horizon browser android"
        assertEquals(
            "${UrlCleaner.DEFAULT_SEARCH_URL_PREFIX}${encode(query)}",
            UrlCleaner.resolveInputToUrl(query),
        )
        val blankResult = UrlCleaner.resolveInputToUrl("   ")
        assertTrue(blankResult.startsWith("https://duckduckgo.com"))
        assertEquals(
            "${UrlCleaner.DEFAULT_SEARCH_URL_PREFIX}${encode("weather")}",
            UrlCleaner.resolveInputToUrl("weather"),
        )
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
