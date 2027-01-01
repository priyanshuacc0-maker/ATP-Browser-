package com.horizon.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.SignalWifi4Bar
import androidx.compose.material.icons.outlined.SignalWifiOff
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.horizon.browser.net.BandwidthMode
import com.horizon.browser.net.DataSavingsTracker
import com.horizon.browser.net.NetworkState
import com.horizon.browser.net.PolicySelection
import com.horizon.browser.net.SavingsSnapshot
import com.horizon.browser.reader.ReaderArticle

private data class QuickShortcut(
    val label: String,
    val url: String,
    val icon: ImageVector,
)

private val DefaultShortcuts = listOf(
    QuickShortcut("Wikipedia", "https://en.m.wikipedia.org/", Icons.Outlined.MenuBook),
    QuickShortcut("DuckDuckGo", "https://html.duckduckgo.com/html/", Icons.Outlined.Search),
    QuickShortcut("GitHub", "https://github.com/", Icons.Outlined.Code),
    QuickShortcut("Reddit", "https://old.reddit.com/", Icons.Outlined.Forum),
    QuickShortcut("News", "https://lite.cnn.com/", Icons.Outlined.Newspaper),
    QuickShortcut("Docs", "https://developer.android.com/docs", Icons.Outlined.Description),
    QuickShortcut("MDN", "https://developer.mozilla.org/", Icons.Outlined.Language),
    QuickShortcut("HN Lite", "https://news.ycombinator.com/", Icons.Outlined.Terminal),
)

/**
 * Zero-network start page featuring a hero data-savings counter, live network status chip,
 * compact omnibox, 2x4 vector-icon shortcuts grid, and quick entry to offline articles.
 */
@Composable
fun StartPage(
    savings: SavingsSnapshot,
    networkState: NetworkState,
    selection: PolicySelection,
    activeMode: BandwidthMode,
    offlineArticles: List<ReaderArticle>,
    onNavigate: (String) -> Unit,
    onOpenDataSaver: () -> Unit,
    onOpenOfflineArticle: (ReaderArticle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = HorizonThemeTokens.extended
    var searchQuery by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Brand row + live network chip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "HORIZON",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                NetworkStatusChip(
                    networkState = networkState,
                    selection = selection,
                    activeMode = activeMode,
                    onClick = onOpenDataSaver,
                )
            }
        }

        // Hero Data Saved card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenDataSaver),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, extended.hairline),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "DATA SAVED",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            shape = RoundedCornerShape(100.dp),
                            color = extended.savingsContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(extended.savingsAccent),
                                )
                                Text(
                                    text = formatActiveModeBadge(selection, activeMode),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extended.onSavingsContainer,
                                )
                            }
                        }
                    }

                    Text(
                        text = DataSavingsTracker.formatBytes(savings.bytesSavedLifetime),
                        style = MaterialTheme.typography.displaySmall,
                        color = extended.savingsAccent,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        MiniMetric(
                            label = "Session",
                            value = DataSavingsTracker.formatBytes(savings.bytesSavedSession),
                        )
                        MiniMetric(
                            label = "Blocked",
                            value = savings.requestsBlocked.toString(),
                        )
                        MiniMetric(
                            label = "CDN Rewrites",
                            value = savings.cdnRewrites.toString(),
                        )
                    }
                }
            }
        }

        // Compact search / URL bar
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search or enter URL",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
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
                                    val query = searchQuery.trim()
                                    if (query.isNotEmpty()) {
                                        onNavigate(query)
                                        searchQuery = ""
                                    }
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Data Saver controls",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable(onClick = onOpenDataSaver),
                    )
                }
            }
        }

        // 2x4 quick-link shortcuts grid (zero network icons)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "SHORTCUTS",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DefaultShortcuts.chunked(4).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowItems.forEach { shortcut ->
                            ShortcutTile(
                                shortcut = shortcut,
                                onClick = { onNavigate(shortcut.url) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(4 - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Saved Offline Articles quick entry (only shown when articles exist)
        if (offlineArticles.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.OfflinePin,
                                contentDescription = null,
                                tint = extended.savingsAccent,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "SAVED OFFLINE",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "${offlineArticles.size} cached · 0 B network",
                            style = MaterialTheme.typography.labelSmall,
                            color = extended.savingsAccent,
                        )
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, extended.hairline),
                    ) {
                        Column {
                            offlineArticles.take(4).forEachIndexed { index, article ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenOfflineArticle(article) }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Article,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = article.title.ifBlank { article.url },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = article.url,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (index < offlineArticles.take(4).lastIndex) {
                                    HorizontalDivider(color = extended.hairline)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkStatusChip(
    networkState: NetworkState,
    selection: PolicySelection,
    activeMode: BandwidthMode,
    onClick: () -> Unit,
) {
    val extended = HorizonThemeTokens.extended
    val icon = when {
        !networkState.isConnected -> Icons.Outlined.SignalWifiOff
        networkState.transportLabel == "Wi-Fi" -> Icons.Outlined.SignalWifi4Bar
        else -> Icons.Outlined.SignalCellularAlt
    }
    val meteringText = when {
        !networkState.isConnected -> "Offline"
        networkState.isMetered -> "${networkState.transportLabel} · Metered"
        networkState.downstreamKbps >= 5_000 -> "${networkState.transportLabel} · Fast"
        else -> "${networkState.transportLabel} · Unmetered"
    }

    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(100.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.hairline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (networkState.isConnected) extended.savingsAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = meteringText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ShortcutTile(
    shortcut: QuickShortcut,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = HorizonThemeTokens.extended
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.hairline),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = shortcut.icon,
                    contentDescription = shortcut.label,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = shortcut.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MiniMetric(
    label: String,
    value: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

internal fun formatActiveModeBadge(
    selection: PolicySelection,
    activeMode: BandwidthMode,
): String {
    val modeShort = when (activeMode) {
        BandwidthMode.ULTRA_CONSERVATIVE -> "ULTRA 2G"
        BandwidthMode.DEFERRED -> "DEFERRED"
        BandwidthMode.BALANCED -> "BALANCED"
        BandwidthMode.FULL -> "FULL"
    }
    return if (selection == PolicySelection.AUTO) {
        "AUTO → $modeShort"
    } else {
        modeShort
    }
}
