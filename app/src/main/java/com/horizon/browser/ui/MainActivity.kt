package com.horizon.browser.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.horizon.browser.engine.HorizonEngine
import com.horizon.browser.net.ByteBudgeter
import com.horizon.browser.net.DataSaverConfig
import com.horizon.browser.net.DataSavingsTracker
import com.horizon.browser.net.NetworkMonitor
import com.horizon.browser.net.PolicySelection
import com.horizon.browser.reader.OfflineVault
import com.horizon.browser.reader.ReaderArticle

/**
 * Single-activity entry point for Horizon Browser.
 *
 * Initializes [NetworkMonitor], [DataSavingsTracker], [ByteBudgeter], [OfflineVault],
 * and [HorizonEngine], handles incoming `ACTION_VIEW` `http`/`https` intents, and renders
 * the monochrome edge-to-edge [HorizonTheme] Compose UI.
 */
class MainActivity : ComponentActivity() {

    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var savingsTracker: DataSavingsTracker
    private lateinit var byteBudgeter: ByteBudgeter
    private lateinit var offlineVault: OfflineVault

    private var configState by mutableStateOf(DataSaverConfig())
    private var offlineArticlesState by mutableStateOf<List<ReaderArticle>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        networkMonitor = NetworkMonitor(applicationContext)
        savingsTracker = DataSavingsTracker(applicationContext)
        byteBudgeter = ByteBudgeter()
        offlineVault = OfflineVault(applicationContext)
        configState = loadConfig()
        offlineArticlesState = offlineVault.list()

        HorizonEngine.init(
            context = applicationContext,
            networkMonitor = networkMonitor,
            savingsTracker = savingsTracker,
            byteBudgeter = byteBudgeter,
            initialConfig = configState,
        )
        handleIncomingIntent(intent)

        setContent {
            HorizonTheme {
                val networkState by networkMonitor.state.collectAsState()
                val savings by savingsTracker.snapshot.collectAsState()
                val activeMode = remember(networkState, configState.selection) {
                    byteBudgeter.recommendMode(
                        selection = configState.selection,
                        isMetered = networkState.isMetered,
                        downstreamKbpsHint = networkState.downstreamKbps,
                        nowMs = SystemClock.elapsedRealtime(),
                    )
                }

                BrowserScreen(
                    config = configState,
                    activeMode = activeMode,
                    networkState = networkState,
                    savings = savings,
                    offlineArticles = offlineArticlesState,
                    onConfigChange = { updated ->
                        configState = updated
                        persistConfig(updated)
                        HorizonEngine.updateConfig(updated)
                    },
                    onResetStats = {
                        savingsTracker.resetAll()
                    },
                    onOpenDownloads = {
                        openSystemDownloads()
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        networkMonitor.start()
        offlineArticlesState = offlineVault.list()
    }

    override fun onStop() {
        networkMonitor.stop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val scheme = uri.scheme?.lowercase() ?: return
        if (scheme == "http" || scheme == "https") {
            HorizonEngine.loadUrl(uri.toString())
        }
    }

    private fun openSystemDownloads() {
        runCatching {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        }
    }

    private fun loadConfig(): DataSaverConfig {
        val prefs = getSharedPreferences(PREFS_CONFIG, Context.MODE_PRIVATE)
        val selectionName = prefs.getString(KEY_SELECTION, PolicySelection.AUTO.name)
        val selection = runCatching {
            PolicySelection.valueOf(selectionName ?: PolicySelection.AUTO.name)
        }.getOrDefault(PolicySelection.AUTO)

        return DataSaverConfig(
            selection = selection,
            cdnDownscale = prefs.getBoolean(KEY_CDN_DOWNSCALE, true),
            zeroByteFonts = prefs.getBoolean(KEY_ZERO_BYTE_FONTS, true),
            blockTelemetry = prefs.getBoolean(KEY_BLOCK_TELEMETRY, true),
            audioFirst = prefs.getBoolean(KEY_AUDIO_FIRST, true),
            forceLazyMedia = prefs.getBoolean(KEY_FORCE_LAZY_MEDIA, true),
            predictivePrefetch = prefs.getBoolean(KEY_PREDICTIVE_PREFETCH, true),
            nearbyMesh = prefs.getBoolean(KEY_NEARBY_MESH, true),
        )
    }

    private fun persistConfig(config: DataSaverConfig) {
        getSharedPreferences(PREFS_CONFIG, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTION, config.selection.name)
            .putBoolean(KEY_CDN_DOWNSCALE, config.cdnDownscale)
            .putBoolean(KEY_ZERO_BYTE_FONTS, config.zeroByteFonts)
            .putBoolean(KEY_BLOCK_TELEMETRY, config.blockTelemetry)
            .putBoolean(KEY_AUDIO_FIRST, config.audioFirst)
            .putBoolean(KEY_FORCE_LAZY_MEDIA, config.forceLazyMedia)
            .putBoolean(KEY_PREDICTIVE_PREFETCH, config.predictivePrefetch)
            .putBoolean(KEY_NEARBY_MESH, config.nearbyMesh)
            .apply()
    }

    companion object {
        private const val PREFS_CONFIG = "horizon_config"
        private const val KEY_SELECTION = "selection"
        private const val KEY_CDN_DOWNSCALE = "cdn_downscale"
        private const val KEY_ZERO_BYTE_FONTS = "zero_byte_fonts"
        private const val KEY_BLOCK_TELEMETRY = "block_telemetry"
        private const val KEY_AUDIO_FIRST = "audio_first"
        private const val KEY_FORCE_LAZY_MEDIA = "force_lazy_media"
        private const val KEY_PREDICTIVE_PREFETCH = "predictive_prefetch"
        private const val KEY_NEARBY_MESH = "nearby_mesh"
    }
}
