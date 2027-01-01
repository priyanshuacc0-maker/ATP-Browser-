package com.horizon.browser.core

import com.horizon.browser.net.PredictivePrefetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineGenomeVaultTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `stores and retrieves compressed HTML snapshots keyed by cleaned URL`() {
        val store = LocalCasStore(tempFolder.newFolder("cas"), maxBytes = 10L * 1024L * 1024L)
        val vault = OfflineGenomeVault(store)

        val rawUrl = "https://example.com/news/story?id=7&utm_source=social&fbclid=drop"
        val cleanUrl = "https://example.com/news/story?id=7"
        val html = "<html><body><article><h1>Horizon Path A</h1><p>" +
            "Offline-first web genome snapshot content repeated for compression testing. ".repeat(10) +
            "</p></article></body></html>"

        assertTrue(vault.putPage(rawUrl, html, savedAtMs = 1_000L))
        assertTrue(vault.hasFreshPage(cleanUrl, nowMs = 5_000L))

        val loaded = vault.getPage(cleanUrl, maxAgeMs = 60_000L, nowMs = 5_000L)
        assertNotNull(loaded)
        assertEquals(cleanUrl, loaded!!.url)
        assertEquals(html, loaded.html)
        assertTrue("Expected gzip compression to shrink payload", loaded.byteSize < html.length)

        // Expired snapshot returns null
        assertNull(vault.getPage(cleanUrl, maxAgeMs = 1_000L, nowMs = 5_000L))
    }

    @Test
    fun `filters sensitive auth and checkout paths from predictive prefetch`() {
        assertTrue(PredictivePrefetcher.isSensitivePath("https://example.com/login"))
        assertTrue(PredictivePrefetcher.isSensitivePath("https://example.com/oauth/authorize?client_id=1"))
        assertTrue(PredictivePrefetcher.isSensitivePath("https://shop.example.com/checkout/step1"))
        assertTrue(PredictivePrefetcher.isSensitivePath("https://pay.example.com/billing"))
        assertFalse(PredictivePrefetcher.isSensitivePath("https://en.m.wikipedia.org/wiki/Mesh_networking"))
        assertFalse(PredictivePrefetcher.isSensitivePath("https://news.ycombinator.com/item?id=12345"))
    }
}
