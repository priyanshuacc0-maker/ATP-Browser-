package com.horizon.browser.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CdnRewriterTest {

    @Test
    fun `rewrites Cloudinary URLs with and without existing transforms`() {
        val plain = "https://res.cloudinary.com/demo/image/upload/v169000/sample.jpg"
        assertEquals(
            "https://res.cloudinary.com/demo/image/upload/f_auto,q_55,w_480,c_limit/v169000/sample.jpg",
            CdnRewriter.rewriteImageUrl(plain, maxWidth = 480, quality = 55),
        )

        val transformed = "https://res.cloudinary.com/demo/image/upload/w_1600,q_90,e_blur/sample.jpg"
        val rewritten = CdnRewriter.rewriteImageUrl(transformed, maxWidth = 360, quality = 45)
        assertTrue(rewritten.contains("/image/upload/f_auto,q_45,w_360,c_limit,e_blur/sample.jpg"))
    }

    @Test
    fun `rewrites Imgix URLs by host and by ixlib query hint`() {
        val byHost = "https://photos.imgix.net/hero.jpg?w=2000&q=95"
        val rewrittenHost = CdnRewriter.rewriteImageUrl(byHost, maxWidth = 720, quality = 65)
        assertTrue(rewrittenHost.contains("w=720"))
        assertTrue(rewrittenHost.contains("q=65"))
        assertTrue(rewrittenHost.contains("fit=max"))
        assertTrue(rewrittenHost.contains("auto=format%2Ccompress"))

        val byHint = "https://cdn.example.com/photo.jpg?ixlib=rb-4.0.3&w=1800"
        val rewrittenHint = CdnRewriter.rewriteImageUrl(byHint, maxWidth = 480, quality = 55)
        assertTrue(rewrittenHint.contains("ixlib=rb-4.0.3"))
        assertTrue(rewrittenHint.contains("w=480"))
        assertTrue(rewrittenHint.contains("q=55"))
    }

    @Test
    fun `rewrites Cloudflare Image Resizing URLs`() {
        val url = "https://example.com/cdn-cgi/image/width=1920,dpr=2,quality=90/assets/banner.jpg"
        val rewritten = CdnRewriter.rewriteImageUrl(url, maxWidth = 480, quality = 55)

        assertTrue(rewritten.contains("/cdn-cgi/image/"))
        assertTrue(rewritten.contains("width=480"))
        assertTrue(rewritten.contains("quality=55"))
        assertTrue(rewritten.contains("format=auto"))
        assertTrue(rewritten.contains("dpr=2"))
        assertTrue(rewritten.endsWith("/assets/banner.jpg"))
    }

    @Test
    fun `rewrites Fastly IO URLs by host and by auto webp hint`() {
        val byHost = "https://media.global.ssl.fastly.net/gallery/pic.jpg?width=1600"
        val rewrittenHost = CdnRewriter.rewriteImageUrl(byHost, maxWidth = 480, quality = 60)
        assertTrue(rewrittenHost.contains("width=480"))
        assertTrue(rewrittenHost.contains("quality=60"))
        assertTrue(rewrittenHost.contains("auto=webp"))

        val byHint = "https://static.example.org/img.png?auto=webp&fit=bounds"
        val rewrittenHint = CdnRewriter.rewriteImageUrl(byHint, maxWidth = 360, quality = 45)
        assertTrue(rewrittenHint.contains("width=360"))
        assertTrue(rewrittenHint.contains("quality=45"))
        assertTrue(rewrittenHint.contains("fit=bounds"))
    }

    @Test
    fun `rewrites Shopify CDN URLs`() {
        val shopifyCdn = "https://cdn.shopify.com/s/files/1/0001/products/shoe.jpg?v=12345"
        val rewrittenCdn = CdnRewriter.rewriteImageUrl(shopifyCdn, maxWidth = 480, quality = 55)
        assertTrue(rewrittenCdn.contains("v=12345"))
        assertTrue(rewrittenCdn.contains("width=480"))

        val shopPath = "https://store.example.com/cdn/shop/files/jacket.jpg"
        val rewrittenPath = CdnRewriter.rewriteImageUrl(shopPath, maxWidth = 360, quality = 45)
        assertTrue(rewrittenPath.contains("width=360"))
    }

    @Test
    fun `rewrites Unsplash URLs while preserving ixid`() {
        val url = "https://images.unsplash.com/photo-12345?ixid=M3wxMjA3fDB8MHxwaG90by1wYWdl&w=2400&q=80"
        val rewritten = CdnRewriter.rewriteImageUrl(url, maxWidth = 720, quality = 65)

        assertTrue(rewritten.contains("ixid=M3wxMjA3fDB8MHxwaG90by1wYWdl"))
        assertTrue(rewritten.contains("w=720"))
        assertTrue(rewritten.contains("q=65"))
        assertTrue(rewritten.contains("auto=format"))
        assertTrue(rewritten.contains("fit=max"))
    }

    @Test
    fun `rewrites YouTube maxresdefault to mqdefault or hqdefault based on maxWidth`() {
        val thumb = "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg"
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
            CdnRewriter.rewriteImageUrl(thumb, maxWidth = 360, quality = 45),
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            CdnRewriter.rewriteImageUrl(thumb, maxWidth = 480, quality = 55),
        )
        assertEquals(
            thumb,
            CdnRewriter.rewriteImageUrl(thumb, maxWidth = 720, quality = 65),
        )
    }

    @Test
    fun `rewrites Wikimedia Commons thumbnail width only when larger than maxWidth`() {
        val wikiLarge = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Photo.jpg/1280px-Photo.jpg"
        assertEquals(
            "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Photo.jpg/480px-Photo.jpg",
            CdnRewriter.rewriteImageUrl(wikiLarge, maxWidth = 480, quality = 55),
        )

        val wikiSmall = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Photo.jpg/320px-Photo.jpg"
        assertEquals(
            wikiSmall,
            CdnRewriter.rewriteImageUrl(wikiSmall, maxWidth = 480, quality = 55),
        )
    }

    @Test
    fun `passes through unchanged when maxWidth is unlimited zero or negative`() {
        val url = "https://images.unsplash.com/photo-999?ixid=keepme&w=2000"
        assertEquals(url, CdnRewriter.rewriteImageUrl(url, maxWidth = 0, quality = 85))
        assertEquals(url, CdnRewriter.rewriteImageUrl(url, maxWidth = -100, quality = 85))
    }

    @Test
    fun `strictly bypasses logo icon chart diagram captcha screenshot svg and avatar URLs`() {
        val bypassedUrls = listOf(
            "https://images.unsplash.com/brand-logo.png",
            "https://res.cloudinary.com/demo/image/upload/app-icon.png",
            "https://photos.imgix.net/revenue-chart.png",
            "https://cdn.shopify.com/s/files/1/0001/architecture-diagram.png",
            "https://example.com/cdn-cgi/image/width=800/captcha/challenge.jpg",
            "https://media.global.ssl.fastly.net/ui-screenshot-2027.png",
            "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Map.svg/1200px-Map.svg",
            "https://images.unsplash.com/user-avatar-01.jpg",
        )

        for (url in bypassedUrls) {
            assertEquals("Expected bypass for URL: $url", url, CdnRewriter.rewriteImageUrl(url, maxWidth = 360, quality = 45))
        }
    }

    @Test
    fun `clamps quality and ignores non-http or unsupported hosts`() {
        val unsplash = "https://images.unsplash.com/photo-1"
        assertTrue(CdnRewriter.rewriteImageUrl(unsplash, maxWidth = 480, quality = 0).contains("q=1"))
        assertTrue(CdnRewriter.rewriteImageUrl(unsplash, maxWidth = 480, quality = 150).contains("q=100"))

        val dataUri = "data:image/png;base64,iVBORw0KGgo="
        assertEquals(dataUri, CdnRewriter.rewriteImageUrl(dataUri, maxWidth = 360, quality = 45))

        val unknown = "https://example.com/static/photo.jpg"
        assertEquals(unknown, CdnRewriter.rewriteImageUrl(unknown, maxWidth = 360, quality = 45))
    }
}
