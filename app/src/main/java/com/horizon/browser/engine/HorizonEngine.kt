package com.horizon.browser.engine

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.horizon.browser.core.LocalCasStore
import com.horizon.browser.core.OfflineGenomeVault
import com.horizon.browser.core.UrlCleaner
import com.horizon.browser.net.BandwidthMode
import com.horizon.browser.net.ByteBudgeter
import com.horizon.browser.net.DataSaverConfig
import com.horizon.browser.net.DataSavingsTracker
import com.horizon.browser.net.NearbyMeshShare
import com.horizon.browser.net.NetworkMonitor
import com.horizon.browser.net.PredictivePrefetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import java.util.UUID

/**
 * Singleton GeckoView engine wrapper and native WebExtension bridge for Horizon Browser.
 *
 * Enforces a strict single-live-session policy: only the active [HorizonTab] holds an
 * open [GeckoSession]; all other tabs are hibernated to minimize RAM and background traffic.
 */
object HorizonEngine {
    private const val TAG = "HorizonEngine"
    private const val EXTENSION_URI = "resource://android/assets/horizon_ext/"
    private const val EXTENSION_ID = "horizon-engine@horizon.browser"
    private const val NATIVE_APP = "horizon"
    private const val DEFAULT_HOME_URL = "about:blank"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var runtime: GeckoRuntime? = null
    private var installedExtension: WebExtension? = null
    private var activePort: WebExtension.Port? = null
    private var configObserverJob: Job? = null

    private var networkMonitor: NetworkMonitor? = null
    private var savingsTracker: DataSavingsTracker? = null
    private var byteBudgeter: ByteBudgeter = ByteBudgeter()
    private var casStore: LocalCasStore? = null
    private var genomeVault: OfflineGenomeVault? = null
    private var predictivePrefetcher: PredictivePrefetcher? = null
    private var nearbyMeshShare: NearbyMeshShare? = null

    private val _meshPeerCount = MutableStateFlow(0)
    val meshPeerCount: StateFlow<Int> = _meshPeerCount.asStateFlow()

    private val _cachedPagesCount = MutableStateFlow(0)
    val cachedPagesCount: StateFlow<Int> = _cachedPagesCount.asStateFlow()

    private val _config = MutableStateFlow(DataSaverConfig())
    val config: StateFlow<DataSaverConfig> = _config.asStateFlow()

    // Cumulative counters previously received from background.js so we only record deltas.
    private var lastExtBytesSaved = 0L
    private var lastExtRequestsBlocked = 0L
    private var lastExtCdnRewrites = 0L
    private var lastExtFontBytesSaved = 0L

    private val _tabs = MutableStateFlow<List<HorizonTab>>(emptyList())
    val tabs: StateFlow<List<HorizonTab>> = _tabs.asStateFlow()

    private val _activeTab = MutableStateFlow<HorizonTab?>(null)
    val activeTab: StateFlow<HorizonTab?> = _activeTab.asStateFlow()

    private val _currentSession = MutableStateFlow<GeckoSession?>(null)
    val currentSession: StateFlow<GeckoSession?> = _currentSession.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val messageDelegate = object : WebExtension.MessageDelegate {
        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender
        ): GeckoResult<Any>? {
            if (nativeApp != NATIVE_APP) return null
            val payload = message as? JSONObject ?: return null

            return when (payload.optString("type")) {
                "stats" -> {
                    handleStatsMessage(payload)
                    GeckoResult.fromValue(JSONObject().put("ok", true))
                }
                "getConfig" -> {
                    GeckoResult.fromValue(buildConfigJson())
                }
                else -> null
            }
        }

        override fun onConnect(port: WebExtension.Port) {
            if (port.name != NATIVE_APP) return
            activePort?.disconnect()
            activePort = port
            port.setDelegate(portDelegate)
            // Push initial configuration immediately on connect.
            pushConfigToExtension()
        }
    }

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val payload = message as? JSONObject ?: return
            when (payload.optString("type")) {
                "stats" -> handleStatsMessage(payload)
                "getConfig", "ready" -> pushConfigToExtension()
                "prefetchCandidates" -> handlePrefetchCandidates(payload)
                "cachePageSnapshot" -> handleCachePageSnapshot(payload)
            }
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (activePort === port) {
                activePort = null
            }
        }
    }

    /**
     * Initializes the singleton [GeckoRuntime] with low-bandwidth settings, installs the
     * built-in Horizon WebExtension, and begins observing Data Saver & network mode changes.
     */
    @Synchronized
    fun init(
        context: Context,
        networkMonitor: NetworkMonitor? = null,
        savingsTracker: DataSavingsTracker? = null,
        byteBudgeter: ByteBudgeter? = null,
        initialConfig: DataSaverConfig = _config.value,
    ) {
        val appContext = context.applicationContext
        val resolvedMonitor = networkMonitor ?: this.networkMonitor ?: NetworkMonitor(appContext)
        val resolvedTracker = savingsTracker ?: this.savingsTracker ?: DataSavingsTracker(appContext)
        this.networkMonitor = resolvedMonitor
        this.savingsTracker = resolvedTracker
        if (byteBudgeter != null) {
            this.byteBudgeter = byteBudgeter
        }
        val store = this.casStore ?: LocalCasStore(appContext).also { this.casStore = it }
        val vault = this.genomeVault ?: OfflineGenomeVault(store).also { this.genomeVault = it }
        if (this.predictivePrefetcher == null) {
            this.predictivePrefetcher = PredictivePrefetcher(vault, this.byteBudgeter, resolvedTracker)
        }
        if (this.nearbyMeshShare == null) {
            val mesh = NearbyMeshShare(appContext, store, resolvedTracker)
            this.nearbyMeshShare = mesh
            scope.launch {
                mesh.peerCount.collect { _meshPeerCount.value = it }
            }
        }
        _config.value = initialConfig
        syncMeshLifecycle()

        if (runtime != null) {
            pushConfigToExtension()
            return
        }

        val contentBlockingSettings = ContentBlocking.Settings.Builder()
            .antiTracking(ContentBlocking.AntiTracking.STRICT)
            .build()

        val settings = GeckoRuntimeSettings.Builder()
            .aboutConfigEnabled(false)
            .automaticFontSizeAdjustment(true)
            .javaScriptEnabled(true)
            .contentBlocking(contentBlockingSettings)
            .build()

        val geckoRuntime = GeckoRuntime.create(appContext, settings)
        runtime = geckoRuntime

        installBuiltInExtension(geckoRuntime)
        startObservingConfig()

        if (_tabs.value.isEmpty()) {
            newTab(DEFAULT_HOME_URL, isPrivate = false)
        }
        _isReady.value = true
    }

    /**
     * Updates the active [DataSaverConfig] and pushes the effective policy to the extension.
     */
    fun updateConfig(config: DataSaverConfig) {
        _config.value = config
        if (!config.predictivePrefetch) {
            predictivePrefetcher?.cancelPending()
        }
        syncMeshLifecycle()
        pushConfigToExtension()
    }

    fun getCachedGenomePage(url: String): OfflineGenomeVault.CachedPage? =
        genomeVault?.getPage(url)

    /**
     * Attaches the currently active [GeckoSession] to a [GeckoView].
     */
    fun attachToView(view: GeckoView) {
        val tab = _activeTab.value ?: return
        val rt = runtime ?: return
        val session = activateTabSession(tab, rt)
        if (view.session !== session) {
            if (view.session != null) {
                view.releaseSession()
            }
            view.setSession(session)
        }
    }

    /**
     * Navigates the active tab to [input], applying [UrlCleaner.resolveInputToUrl] and
     * [UrlCleaner.cleanNavigationUrl] before loading.
     */
    fun loadUrl(input: String) {
        val resolved = UrlCleaner.resolveInputToUrl(input)
        val cleaned = UrlCleaner.cleanNavigationUrl(resolved)
        val tab = _activeTab.value ?: newTab(cleaned, isPrivate = false)
        val rt = runtime ?: return

        tab.updateUrl(cleaned)
        val session = activateTabSession(tab, rt)

        // Zero-network instant restore when offline and a fresh genome snapshot exists.
        val netConnected = networkMonitor?.state?.value?.isConnected ?: true
        val cached = if (!netConnected && !tab.isPrivate) genomeVault?.getPage(cleaned) else null
        if (cached != null) {
            savingsTracker?.recordSavedBytes(cached.html.length.toLong())
            session.load(
                GeckoSession.Loader().data(cached.html.toByteArray(Charsets.UTF_8), "text/html")
            )
            return
        }

        session.loadUri(cleaned)
    }

    fun goBack() {
        _activeTab.value?.session?.goBack()
    }

    fun goForward() {
        _activeTab.value?.session?.goForward()
    }

    fun reload() {
        _activeTab.value?.session?.reload()
    }

    fun stop() {
        _activeTab.value?.session?.stop()
    }

    /**
     * Creates a new tab, hibernates all other tabs so only one [GeckoSession] stays live,
     * and optionally loads [url] immediately.
     */
    fun newTab(url: String = DEFAULT_HOME_URL, isPrivate: Boolean = false): HorizonTab {
        val cleanedUrl = if (url.isBlank() || url == DEFAULT_HOME_URL) {
            DEFAULT_HOME_URL
        } else {
            UrlCleaner.cleanNavigationUrl(UrlCleaner.resolveInputToUrl(url))
        }

        val tab = HorizonTab(
            id = UUID.randomUUID().toString(),
            isPrivate = isPrivate,
            initialUrl = cleanedUrl
        )
        _tabs.value = _tabs.value + tab
        selectTab(tab.id)
        return tab
    }

    /**
     * Switches to the tab matching [id], hibernating every other tab to enforce the
     * single-live-session budget and lazily restoring the target tab's URL if needed.
     */
    fun selectTab(id: String) {
        val target = _tabs.value.find { it.id == id } ?: return
        val rt = runtime

        // Hibernate all inactive tabs first to free RAM and stop background requests.
        _tabs.value.forEach { tab ->
            if (tab.id != target.id && !tab.isHibernated.value) {
                tab.hibernate()
            }
        }

        _activeTab.value = target
        if (rt != null) {
            val existing = target.session
            val wasHibernated = existing == null || !existing.isOpen
            val session = activateTabSession(target, rt)
            val savedUrl = target.url.value
            if (wasHibernated && savedUrl.isNotBlank() && savedUrl != DEFAULT_HOME_URL) {
                session.loadUri(savedUrl)
            }
        }
    }

    /**
     * Closes the tab matching [id], hibernating its session and selecting a neighboring
     * tab (or opening a fresh blank tab if the last tab was closed).
     */
    fun closeTab(id: String) {
        val currentList = _tabs.value
        val index = currentList.indexOfFirst { it.id == id }
        if (index == -1) return

        val removed = currentList[index]
        removed.hibernate()

        val updatedList = currentList.toMutableList().apply { removeAt(index) }
        _tabs.value = updatedList

        if (_activeTab.value?.id == id) {
            if (updatedList.isEmpty()) {
                _activeTab.value = null
                _currentSession.value = null
                newTab(DEFAULT_HOME_URL, isPrivate = false)
            } else {
                val nextIndex = (index - 1).coerceAtLeast(0)
                selectTab(updatedList[nextIndex].id)
            }
        }
    }

    /**
     * Pushes the latest Data Saver configuration and effective [BandwidthMode] to the
     * connected built-in WebExtension port.
     */
    fun pushConfigToExtension() {
        val port = activePort ?: return
        try {
            val message = buildConfigJson().put("type", "configUpdate")
            port.postMessage(message)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to push config update to extension port", e)
        }
    }

    private fun installBuiltInExtension(geckoRuntime: GeckoRuntime) {
        geckoRuntime.webExtensionController
            .ensureBuiltIn(EXTENSION_URI, EXTENSION_ID)
            .accept(
                { extension ->
                    if (extension != null) {
                        installedExtension = extension
                        extension.setMessageDelegate(messageDelegate, NATIVE_APP)
                        _activeTab.value?.session?.webExtensionController?.setMessageDelegate(
                            extension,
                            messageDelegate,
                            NATIVE_APP
                        )
                    }
                },
                { throwable ->
                    Log.e(TAG, "Failed to install built-in WebExtension: $EXTENSION_URI", throwable)
                }
            )
    }

    private fun startObservingConfig() {
        val monitor = networkMonitor ?: return
        configObserverJob?.cancel()
        configObserverJob = scope.launch {
            combine(
                _config,
                monitor.state
            ) { _, _ -> Unit }.collect {
                pushConfigToExtension()
            }
        }
    }

    private fun activateTabSession(tab: HorizonTab, geckoRuntime: GeckoRuntime): GeckoSession {
        val session = tab.ensureSession(geckoRuntime)
        configureSessionDelegates(tab, session)
        installedExtension?.let { ext ->
            session.webExtensionController.setMessageDelegate(ext, messageDelegate, NATIVE_APP)
        }
        _currentSession.value = session
        return session
    }

    private fun configureSessionDelegates(tab: HorizonTab, session: GeckoSession) {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                if (!url.isNullOrBlank()) {
                    tab.updateUrl(url)
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.updateCanGoBack(canGoBack)
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.updateCanGoForward(canGoForward)
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                val cleaned = UrlCleaner.cleanNavigationUrl(request.uri)
                if (cleaned != request.uri && !request.isRedirect) {
                    session.loadUri(cleaned)
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }

            override fun onNewSession(
                session: GeckoSession,
                uri: String
            ): GeckoResult<GeckoSession>? {
                val rt = runtime ?: return null
                val newTab = newTab(DEFAULT_HOME_URL, isPrivate = tab.isPrivate)
                newTab.updateUrl(uri)
                return GeckoResult.fromValue(newTab.ensureSession(rt))
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.updateUrl(url)
                tab.updateLoading(true)
                tab.updateProgress(0)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.updateLoading(false)
                tab.updateProgress(100)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                tab.updateProgress(progress)
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.updateTitle(title.orEmpty())
            }
        }
    }

    private fun handleStatsMessage(payload: JSONObject) {
        val tracker = savingsTracker ?: return
        val bytesSaved = payload.optLong("bytesSaved", 0L).coerceAtLeast(0L)
        val requestsBlocked = payload.optLong("requestsBlocked", 0L).coerceAtLeast(0L)
        val cdnRewrites = payload.optLong("cdnRewrites", 0L).coerceAtLeast(0L)
        val fontBytesSaved = payload.optLong("fontBytesSaved", 0L).coerceAtLeast(0L)

        // background.js emits cumulative session counters; convert to positive deltas.
        if (bytesSaved < lastExtBytesSaved) lastExtBytesSaved = 0L
        if (requestsBlocked < lastExtRequestsBlocked) lastExtRequestsBlocked = 0L
        if (cdnRewrites < lastExtCdnRewrites) lastExtCdnRewrites = 0L
        if (fontBytesSaved < lastExtFontBytesSaved) lastExtFontBytesSaved = 0L

        val deltaBytes = bytesSaved - lastExtBytesSaved
        val deltaBlocked = requestsBlocked - lastExtRequestsBlocked
        val deltaRewrites = cdnRewrites - lastExtCdnRewrites
        val deltaFontBytes = fontBytesSaved - lastExtFontBytesSaved

        lastExtBytesSaved = bytesSaved
        lastExtRequestsBlocked = requestsBlocked
        lastExtCdnRewrites = cdnRewrites
        lastExtFontBytesSaved = fontBytesSaved

        var accountedBytes = 0L
        if (deltaFontBytes > 0L) {
            tracker.recordFontSaved(deltaFontBytes)
            accountedBytes += deltaFontBytes
        }
        repeat(deltaRewrites.coerceAtMost(200L).toInt()) {
            tracker.recordCdnRewrite(0L)
        }
        repeat(deltaBlocked.coerceAtMost(200L).toInt()) {
            tracker.recordBlockedRequest(0L)
        }
        val remainingBytes = (deltaBytes - accountedBytes).coerceAtLeast(0L)
        if (remainingBytes > 0L) {
            tracker.recordSavedBytes(remainingBytes)
        }
    }

    private fun syncMeshLifecycle() {
        val mesh = nearbyMeshShare ?: return
        if (_config.value.nearbyMesh) {
            mesh.start()
        } else {
            mesh.stop()
        }
    }

    private fun handlePrefetchCandidates(payload: JSONObject) {
        val cfg = _config.value
        if (!cfg.predictivePrefetch) return
        val tab = _activeTab.value ?: return
        if (tab.isPrivate) return

        val arr = payload.optJSONArray("urls") ?: return
        val urls = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val u = arr.optString(i, "")
                if (u.isNotBlank()) add(u)
            }
        }
        val net = networkMonitor?.state?.value
        val mode = byteBudgeter.recommendMode(
            selection = cfg.selection,
            isMetered = net?.isMetered ?: true,
            downstreamKbpsHint = net?.downstreamKbps ?: 0,
            nowMs = SystemClock.elapsedRealtime(),
        )
        predictivePrefetcher?.scheduleCandidates(
            urls = urls,
            isPrivate = tab.isPrivate,
            isConnected = net?.isConnected ?: false,
            mode = mode,
        )
    }

    private fun handleCachePageSnapshot(payload: JSONObject) {
        val tab = _activeTab.value
        if (tab?.isPrivate == true) return
        val url = payload.optString("url", "")
        val html = payload.optString("html", "")
        if (url.isBlank() || html.isBlank()) return
        val vault = genomeVault ?: return
        if (vault.putPage(url, html)) {
            _cachedPagesCount.value = vault.cachedCount()
        }
    }

    private fun buildConfigJson(): JSONObject {
        val currentConfig = _config.value
        val netState = networkMonitor?.state?.value
        val mode: BandwidthMode = byteBudgeter.recommendMode(
            selection = currentConfig.selection,
            isMetered = netState?.isMetered ?: true,
            downstreamKbpsHint = netState?.downstreamKbps ?: 0,
            nowMs = SystemClock.elapsedRealtime(),
        )
        return JSONObject()
            .put("mode", mode.name)
            .put("cdnDownscale", currentConfig.cdnDownscale)
            .put("zeroByteFonts", currentConfig.zeroByteFonts)
            .put("blockTelemetry", currentConfig.blockTelemetry)
            .put("audioFirst", currentConfig.audioFirst)
            .put("forceLazyMedia", currentConfig.forceLazyMedia)
    }
}
