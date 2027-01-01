package com.horizon.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.horizon.browser.net.BandwidthMode
import com.horizon.browser.net.DataSaverConfig
import com.horizon.browser.net.DataSavingsTracker
import com.horizon.browser.net.NetworkState
import com.horizon.browser.net.PolicySelection
import com.horizon.browser.net.SavingsSnapshot

private data class ModeOption(
    val selection: PolicySelection,
    val label: String,
)

private val ModeOptions = listOf(
    ModeOption(PolicySelection.AUTO, "Auto"),
    ModeOption(PolicySelection.ULTRA_CONSERVATIVE, "Ultra 2G"),
    ModeOption(PolicySelection.DEFERRED, "Deferred"),
    ModeOption(PolicySelection.BALANCED, "Balanced"),
    ModeOption(PolicySelection.FULL, "Full"),
)

/**
 * Modal bottom sheet exposing Horizon's 3-engine data-saver controls, bandwidth policy
 * selector, live switches, and real-time savings telemetry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataSaverSheet(
    config: DataSaverConfig,
    activeMode: BandwidthMode,
    networkState: NetworkState,
    savings: SavingsSnapshot,
    onConfigChange: (DataSaverConfig) -> Unit,
    onResetStats: () -> Unit,
    onDismiss: () -> Unit,
) {
    val extended = HorizonThemeTokens.extended
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(MaterialTheme.colorScheme.outline),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Horizon Data Saver",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${networkState.transportLabel} · ${activeMode.description}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = extended.savingsContainer,
                ) {
                    Text(
                        text = formatActiveModeBadge(config.selection, activeMode),
                        style = MaterialTheme.typography.labelSmall,
                        color = extended.onSavingsContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            // Mode segmented selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "BANDWIDTH MODE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, extended.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ModeOptions.forEach { option ->
                            val selected = config.selection == option.selection
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (selected) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                    )
                                    .clickable {
                                        onConfigChange(config.copy(selection = option.selection))
                                    }
                                    .padding(vertical = 8.dp, horizontal = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.surface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }

            // Live Engine Switches
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, extended.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    EngineSwitchRow(
                        title = "CDN Image Downscale",
                        subtitle = if (activeMode.maxImageWidth > 0) {
                            "Rewrite images to ≤${activeMode.maxImageWidth}px · q${activeMode.imageQuality}"
                        } else {
                            "Full resolution active in current mode"
                        },
                        checked = config.cdnDownscale,
                        onCheckedChange = { onConfigChange(config.copy(cdnDownscale = it)) },
                    )
                    HorizontalDivider(color = extended.hairline)
                    EngineSwitchRow(
                        title = "Zero-Byte System Fonts",
                        subtitle = "Skip remote WOFF2/TTF downloads",
                        checked = config.zeroByteFonts,
                        onCheckedChange = { onConfigChange(config.copy(zeroByteFonts = it)) },
                    )
                    HorizontalDivider(color = extended.hairline)
                    EngineSwitchRow(
                        title = "Block Telemetry & Ads",
                        subtitle = "Strip trackers, beacons & redirect hops",
                        checked = config.blockTelemetry,
                        onCheckedChange = { onConfigChange(config.copy(blockTelemetry = it)) },
                    )
                    HorizontalDivider(color = extended.hairline)
                    EngineSwitchRow(
                        title = "Audio-First Video Hint",
                        subtitle = "Prefer lightweight media streams",
                        checked = config.audioFirst,
                        onCheckedChange = { onConfigChange(config.copy(audioFirst = it)) },
                    )
                    HorizontalDivider(color = extended.hairline)
                    EngineSwitchRow(
                        title = "Force Lazy Media",
                        subtitle = "Defer off-screen images & iframes",
                        checked = config.forceLazyMedia,
                        onCheckedChange = { onConfigChange(config.copy(forceLazyMedia = it)) },
                    )
                    HorizontalDivider(color = extended.hairline)
                    EngineSwitchRow(
                        title = "Predictive Pre-Loader",
                        subtitle = "Pre-warm top links into offline vault",
                        checked = config.predictivePrefetch,
                        onCheckedChange = { onConfigChange(config.copy(predictivePrefetch = it)) },
                    )
                    HorizontalDivider(color = extended.hairline)
                    EngineSwitchRow(
                        title = "Nearby Air-Gap Mesh",
                        subtitle = "Share verified chunks over local Wi-Fi",
                        checked = config.nearbyMesh,
                        onCheckedChange = { onConfigChange(config.copy(nearbyMesh = it)) },
                    )
                }
            }

            // Live Telemetry Row
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, extended.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TelemetryCell(
                            label = "Bytes Saved",
                            value = DataSavingsTracker.formatBytes(savings.bytesSavedLifetime),
                            accent = true,
                        )
                        TelemetryCell(
                            label = "Requests Blocked",
                            value = savings.requestsBlocked.toString(),
                        )
                        TelemetryCell(
                            label = "CDN Rewrites",
                            value = savings.cdnRewrites.toString(),
                        )
                    }
                    HorizontalDivider(color = extended.hairline)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Fonts saved: ${DataSavingsTracker.formatBytes(savings.fontBytesSaved)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onResetStats) {
                            Icon(
                                imageVector = Icons.Outlined.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(
                                text = "Reset Stats",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val extended = HorizonThemeTokens.extended
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.surface,
                checkedTrackColor = extended.savingsAccent,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        )
    }
}

@Composable
private fun TelemetryCell(
    label: String,
    value: String,
    accent: Boolean = false,
) {
    val extended = HorizonThemeTokens.extended
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = if (accent) extended.savingsAccent else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
