package com.horizon.browser.reader

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Extracted reader-mode article snapshot persisted in [OfflineVault].
 *
 * Uses Android's built-in `org.json` APIs so serialization has zero external dependencies.
 */
data class ReaderArticle(
    val url: String,
    val title: String,
    val byline: String,
    val paragraphs: List<String>,
    val savedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put(KEY_URL, url)
        put(KEY_TITLE, title)
        put(KEY_BYLINE, byline)
        put(KEY_PARAGRAPHS, JSONArray().apply {
            paragraphs.forEach { put(it) }
        })
        put(KEY_SAVED_AT_MS, savedAtMs)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        private const val KEY_URL = "url"
        private const val KEY_TITLE = "title"
        private const val KEY_BYLINE = "byline"
        private const val KEY_PARAGRAPHS = "paragraphs"
        private const val KEY_SAVED_AT_MS = "savedAtMs"

        fun fromJson(json: JSONObject): ReaderArticle {
            val paragraphsArray = json.optJSONArray(KEY_PARAGRAPHS)
            val paragraphs = buildList {
                if (paragraphsArray != null) {
                    for (i in 0 until paragraphsArray.length()) {
                        val text = paragraphsArray.optString(i, "")
                        if (text.isNotEmpty()) {
                            add(text)
                        }
                    }
                }
            }

            return ReaderArticle(
                url = json.optString(KEY_URL, ""),
                title = json.optString(KEY_TITLE, ""),
                byline = json.optString(KEY_BYLINE, ""),
                paragraphs = paragraphs,
                savedAtMs = json.optLong(KEY_SAVED_AT_MS, 0L)
            )
        }

        fun fromJsonString(raw: String): ReaderArticle? {
            if (raw.isBlank()) return null
            return try {
                val article = fromJson(JSONObject(raw))
                article.takeIf { it.url.isNotBlank() }
            } catch (_: JSONException) {
                null
            }
        }
    }
}
