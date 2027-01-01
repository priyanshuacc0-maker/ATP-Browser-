package com.horizon.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.horizon.browser.core.UrlCleaner
import com.horizon.browser.engine.HorizonEngine
import com.horizon.browser.net.BandwidthMode
import com.horizon.browser.net.DataSaverConfig
import com.horizon.browser.net.DataSavingsTracker
import com.horizon.browser.net.NetworkState
import com.horizon.browser.net.SavingsSnapshot
import com.horizon.browser.reader.ReaderArticle
import org.mozilla.geckoview.GeckoView

private const val HOME_URL = "about:blank"

/**
 * Full-screen browser scaffold hosting an edge-to-edge [GeckoView], zero-network [StartPage],
 * thin 2dp top progress bar, thumb-friendly bottom bar, and modal sheets for Data Saver & Tabs.
 */
@Composable
fun BrowserScreen(
    config: DataSaverConfig,
    activeMode: BandwidthMode,
    networkState: NetworkState,
    savings: SavingsSnapshot,
    offlineArticles: List<ReaderArticle>,
    onConfigChange: (DataSaverConfig) -> Unit,
    onResetStats: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = HorizonThemeTokens.extended
    val tabs by HorizonEngine.tabs.collectAsState()
    val activeTab by HorizonEngine.activeTab.collectAsState()
    val currentSession by HorizonEngine.currentSession.collectAsState()

    val tabUrlFlow = activeTab?.url
    val currentUrl = if (tabUrlFlow != null) {
        tabUrlFlow.collectAsState().value
    } else {
        HOME_URL
    }
    val tabProgressFlow = activeTab?.progress
    val progress = if (tabProgressFlow != null) {
        tabProgressFlow.collectAsState().value
    } else {
        0
    }
    val tabLoadingFlow = activeTab?.isLoading
    val isLoading = if (tabLoadingFlow != null) {
        tabLoadingFlow.collectAsState().value
    } else {
        false
    }
    val tabCanGoBackFlow = activeTab?.canGoBack
    val canGoBack = if (tabCanGoBackFlow != null) {
        tabCanGoBackFlow.collectAsState().value
    } else {
        false
    }

    val isStartPage = currentUrl.isBlank() || currentUrl == HOME_URL || currentUrl == "about:home"

    var showDataSaverSheet by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var isEditingUrl by remember { mutableStateOf(false) }
    var urlDraft by remember { mutableStateOf("") }
    var viewingArticle by remember { mutableStateOf<ReaderArticle?>(null) }

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(isEditingUrl) {
        if (isEditingUrl) {
            focusRequester.requestFocus()
        }
    }

    val navigateTo: (String) -> Unit = { rawInput ->
        val resolved = UrlCleaner.resolveInputToUrl(rawInput)
        HorizonEngine.loadUrl(resolved)
        isEditingUrl = false
        focusManager.clearFocus()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Content viewport (GeckoView or StartPage) + 2dp loading indicator
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .statusBarsPadding(),
        ) {
            // Live GeckoView always stays composed when a session exists so tab switching is instant.
            if (!isStartPage) {
                AndroidView(
                    factory = { context ->
                        GeckoView(context).also { view ->
                            HorizonEngine.attachToView(view)
                        }
                    },
                    update = { view ->
                        val session = currentSession
                        if (session != null && view.session !== session) {
                            view.setSession(session)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                StartPage(
                    savings = savings,
                    networkState = networkState,
                    selection = config.selection,
                    activeMode = activeMode,
                    offlineArticles = offlineArticles,
                    onNavigate = navigateTo,
                    onOpenDataSaver = { showDataSaverSheet = true },
                    onOpenOfflineArticle = { viewingArticle = it },
                )
            }

            // Thin 2dp top loading progress bar
            androidx.compose.animation.AnimatedVisibility(
                visible = isLoading && !isStartPage,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                LinearProgressIndicator(
                    progress = { (progress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = extended.savingsAccent,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
        }

        // Thumb-friendly bottom bar
        HorizontalDivider(color = extended.hairline, thickness = 1.dp)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Back button
                IconButton(
                    onClick = {
                        if (canGoBack) {
                            HorizonEngine.goBack()
                        } else if (!isStartPage) {
                            HorizonEngine.loadUrl(HOME_URL)
                        }
                    },
                    enabled = canGoBack || !isStartPage,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = if (canGoBack || !isStartPage) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }

                // URL / Search pill (tap-to-edit + submit)
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .clickable {
                            if (!isEditingUrl) {
                                urlDraft = if (isStartPage) "" else currentUrl
                                isEditingUrl = true
                            }
                        },
                    shape = RoundedCornerShape(100.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isEditingUrl) MaterialTheme.colorScheme.onSurface else extended.hairline,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (activeTab?.isPrivate == true && !isEditingUrl) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = "Private tab",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        if (isEditingUrl) {
                            BasicTextField(
                                value = urlDraft,
                                onValueChange = { urlDraft = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        val input = urlDraft.trim()
                                        if (input.isNotEmpty()) {
                                            navigateTo(input)
                                        } else {
                                            isEditingUrl = false
                                            focusManager.clearFocus()
                                        }
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(focusRequester),
                            )
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear or cancel",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable {
                                        if (urlDraft.isNotEmpty()) {
                                            urlDraft = ""
                                        } else {
                                            isEditingUrl = false
                                            focusManager.clearFocus()
                                        }
                                    },
                            )
                        } else {
                            Text(
                                text = formatUrlPill(currentUrl, isStartPage),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isStartPage) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Live KB/MB Saved Pill (opens DataSaverSheet)
                val savedBytes = if (savings.bytesSavedSession > 0L) {
                    savings.bytesSavedSession
                } else {
                    savings.bytesSavedLifetime
                }
                Surface(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .clickable { showDataSaverSheet = true },
                    shape = RoundedCornerShape(100.dp),
                    color = extended.savingsContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Shield,
                            contentDescription = "Data Saver",
                            tint = extended.savingsAccent,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = formatCompactBytes(savedBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = extended.onSavingsContainer,
                            maxLines = 1,
                        )
                    }
                }

                // Tab count button (opens TabsSheet)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(MaterialTheme.shapes.small)
                        .clickable { showTabsSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .border(
                                width = 1.6.dp,
                                color = MaterialTheme.colorScheme.onSurface,
                                shape = RoundedCornerShape(5.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tabs.size.coerceAtMost(99).toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                // Overflow menu
                Box {
                    IconButton(
                        onClick = { showOverflowMenu = true },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More options",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false },
                        modifier = Modifier.background(MaterialTheme.colorScheme.surface),
                    ) {
                        DropdownMenuItem(
                            text = { Text("Reload") },
                            leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                HorizonEngine.reload()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Stop") },
                            leadingIcon = { Icon(Icons.Outlined.Close, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                HorizonEngine.stop()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Private Tab") },
                            leadingIcon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                HorizonEngine.newTab(HOME_URL, isPrivate = true)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Downloads") },
                            leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                onOpenDownloads()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Home") },
                            leadingIcon = { Icon(Icons.Outlined.Home, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                HorizonEngine.loadUrl(HOME_URL)
                            },
                        )
                    }
                }
            }
        }
    }

    if (showDataSaverSheet) {
        DataSaverSheet(
            config = config,
            activeMode = activeMode,
            networkState = networkState,
            savings = savings,
            onConfigChange = onConfigChange,
            onResetStats = onResetStats,
            onDismiss = { showDataSaverSheet = false },
        )
    }

    if (showTabsSheet) {
        TabsSheet(
            tabs = tabs,
            activeTabId = activeTab?.id,
            onSelectTab = { HorizonEngine.selectTab(it) },
            onCloseTab = { HorizonEngine.closeTab(it) },
            onNewTab = { isPrivate -> HorizonEngine.newTab(HOME_URL, isPrivate = isPrivate) },
            onDismiss = { showTabsSheet = false },
        )
    }

    viewingArticle?.let { article ->
        AlertDialog(
            onDismissRequest = { viewingArticle = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = article.title.ifBlank { "Offline Article" },
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (article.byline.isNotBlank()) {
                        Text(
                            text = article.byline,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    article.paragraphs.forEach { paragraph ->
                        Text(
                            text = paragraph,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val url = article.url
                        viewingArticle = null
                        navigateTo(url)
                    },
                ) {
                    Text("Open Live", color = extended.savingsAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewingArticle = null }) {
                    Text("Close", color = MaterialTheme.colorScheme.onSurface)
                }
            },
        )
    }
}

private fun formatUrlPill(url: String, isStartPage: Boolean): String {
    if (isStartPage) return "Search or enter URL"
    return url
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
        .substringBefore('?')
        .trimEnd('/')
}

private fun formatCompactBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe == 0L) return "0 KB"
    return DataSavingsTracker.formatBytes(safe)
        .replace(".0 ", " ")
}
