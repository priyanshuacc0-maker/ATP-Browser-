package com.horizon.browser.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings

/**
 * Represents a single browser tab backed by a lazily created [GeckoSession].
 *
 * Inactive tabs are hibernated via [hibernate], closing and nulling their underlying
 * [GeckoSession] while preserving [url] and [title] so they can be restored on demand
 * with zero background memory or network usage.
 */
class HorizonTab(
    val id: String,
    val isPrivate: Boolean,
    initialUrl: String
) {
    private val _url = MutableStateFlow(initialUrl)
    val url: StateFlow<String> = _url.asStateFlow()

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _progress = MutableStateFlow(0)
    val progress: StateFlow<Int> = _progress.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    private val _canGoForward = MutableStateFlow(false)
    val canGoForward: StateFlow<Boolean> = _canGoForward.asStateFlow()

    private val _isHibernated = MutableStateFlow(true)
    val isHibernated: StateFlow<Boolean> = _isHibernated.asStateFlow()

    /**
     * Live [GeckoSession] for this tab, or `null` when lazily uninitialized or hibernated.
     */
    var session: GeckoSession? = null
        private set

    /**
     * Returns the open [GeckoSession] for this tab, creating and opening a new one
     * on [runtime] with tracking protection enabled if it is absent or closed.
     */
    fun ensureSession(runtime: GeckoRuntime): GeckoSession {
        val existing = session
        if (existing != null && existing.isOpen) {
            _isHibernated.value = false
            return existing
        }

        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(isPrivate)
            .useTrackingProtection(true)
            .build()

        val newSession = GeckoSession(settings)
        newSession.open(runtime)
        session = newSession
        _isHibernated.value = false
        return newSession
    }

    /**
     * Closes and releases the active [GeckoSession] to eliminate background bandwidth
     * and memory usage while preserving [url] and [title] for lazy restoration.
     */
    fun hibernate() {
        val activeSession = session
        session = null
        if (activeSession != null && activeSession.isOpen) {
            activeSession.close()
        }
        _isLoading.value = false
        _progress.value = 0
        _isHibernated.value = true
    }

    internal fun updateUrl(value: String) {
        _url.value = value
    }

    internal fun updateTitle(value: String) {
        _title.value = value
    }

    internal fun updateProgress(value: Int) {
        _progress.value = value.coerceIn(0, 100)
    }

    internal fun updateLoading(value: Boolean) {
        _isLoading.value = value
    }

    internal fun updateCanGoBack(value: Boolean) {
        _canGoBack.value = value
    }

    internal fun updateCanGoForward(value: Boolean) {
        _canGoForward.value = value
    }
}
