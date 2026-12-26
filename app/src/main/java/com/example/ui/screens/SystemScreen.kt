package com.example.ui.screens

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.prefs.ShareBoxSettings
import com.example.transfer.compat.CompatibilityInspector
import com.example.transfer.model.CompatibilityEntry
import com.example.transfer.model.DeviceCapabilitiesSnapshot
import com.example.transfer.model.TransferDirection
import com.example.transfer.model.TransferItemKind
import com.example.transfer.model.TransferJob
import com.example.transfer.model.TransferStatus
import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.TransportState
import com.example.transfer.model.WifiBand
import com.example.transfer.storage.ObbTransferHelper
import com.example.ui.components.MonoBadge
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.components.icon
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldTertiary

/**
 * Secondary "More" page housing everything tucked away from the clean SHAREit-style Home screen:
 *  - Concurrent transport switches & Wi-Fi band selector (5 GHz / 2.4 GHz)
 *  - Background foreground service toggle & pause/resume
 *  - Full transfer history & OBB SAF export handoff
 *  - Device telemetry, Doze / Battery Saver status, runtime permissions, tuning & API 21–37 matrix
 */
@Composable
fun SystemScreen(
    settings: ShareBoxSettings,
    capabilities: DeviceCapabilitiesSnapshot,
    transports: List<TransportSnapshot>,
    isServiceRunning: Boolean,
    isPaused: Boolean,
    historyRecords: List<TransferJob>,
    onToggleService: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleTransport: (TransportId, Boolean) -> Unit,
    onSelectBand: (WifiBand) -> Unit,
    onExportObb: (TransferJob) -> Unit,
    onOpenFile: (TransferJob) -> Unit,
    onClearHistory: () -> Unit,
    onRefresh: () -> Unit,
    onRequestPermissions: (List<String>) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSaveDeviceName: (String) -> Unit,
    onSelectParallelStreams: (Int) -> Unit,
    onToggleSha256: (Boolean) -> Unit,
) {
    var nameDraft by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Service & Transports
            item {
                SectionHeader(
                    title = "Transports & Bands",
                    subtitle = "Run one or multiple transports concurrently",
                    trailing = {
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.testTag("refresh_capabilities_button"),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onToggleService,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isServiceRunning) Color(0xFFDC2626) else MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("toggle_service_button"),
                    ) {
                        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isServiceRunning) "Stop Service" else "Start Service")
                    }
                    OutlinedButton(
                        onClick = onTogglePause,
                        modifier = Modifier.testTag("toggle_pause_button"),
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (isPaused) "Resume" else "Pause")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WifiBand.entries.forEach { band ->
                        FilterChip(
                            selected = settings.preferredBand == band,
                            onClick = { onSelectBand(band) },
                            label = { Text(band.shortLabel, maxLines = 1) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("band_chip_${band.name.lowercase()}"),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    transports.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pair.forEach { snap ->
                                CompactTransportCard(
                                    snapshot = snap,
                                    onToggle = { onToggleTransport(snap.id, !snap.enabled) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // Transfer History
            if (historyRecords.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Transfer History",
                        subtitle = "${historyRecords.size} record(s)",
                        trailing = {
                            IconButton(
                                onClick = onClearHistory,
                                modifier = Modifier.testTag("clear_history_button"),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear history")
                            }
                        },
                    )
                }
                items(historyRecords.take(20), key = { "more_hist_${it.id}" }) { job ->
                    MoreHistoryRow(
                        job = job,
                        onExportObb = { onExportObb(job) },
                        onOpen = { onOpenFile(job) },
                    )
                }
            }

            // Device Telemetry
            item {
                SectionHeader(
                    title = "Device Telemetry",
                    subtitle = "${capabilities.deviceModel} · Android ${capabilities.releaseName} (API ${capabilities.sdkInt})",
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TelemetryMiniCard("5 GHz Radio", if (capabilities.supports5Ghz) "Supported" else "2.4 Only", capabilities.supports5Ghz, Modifier.weight(1f))
                    TelemetryMiniCard("Wi-Fi Direct", if (capabilities.hasWifiDirect) "Ready" else "Missing", capabilities.hasWifiDirect, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TelemetryMiniCard("USB Host / Acc", if (capabilities.hasUsbHost || capabilities.hasUsbAccessory) "Yes" else "No", capabilities.hasUsbHost || capabilities.hasUsbAccessory, Modifier.weight(1f))
                    TelemetryMiniCard("Bluetooth", if (capabilities.bluetoothEnabled) "Enabled" else if (capabilities.hasBluetooth) "Off" else "Missing", capabilities.bluetoothEnabled, Modifier.weight(1f))
                }
                if (capabilities.localIpv4Addresses.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("Active Network Interfaces", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            capabilities.localIpv4Addresses.forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            // Doze & Battery Survival
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Doze & Battery Survival", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill(
                                label = if (capabilities.isIgnoringBatteryOptimizations) "UNRESTRICTED" else "OPTIMIZED",
                                active = capabilities.isIgnoringBatteryOptimizations,
                                warning = !capabilities.isIgnoringBatteryOptimizations,
                            )
                            StatusPill(
                                label = if (capabilities.isPowerSaveMode) "BATTERY SAVER" else "NORMAL",
                                active = !capabilities.isPowerSaveMode,
                                warning = capabilities.isPowerSaveMode,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "connectedDevice|dataSync foreground service with bounded PARTIAL_WAKE_LOCK & low-latency WifiLock keeps transfers and HTTP Host alive with the screen off.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = onOpenBatterySettings,
                            modifier = Modifier.fillMaxWidth().testTag("battery_settings_button"),
                        ) {
                            Text("Battery Optimization Settings")
                        }
                    }
                }
            }

            // Runtime Permissions
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Runtime Permissions (API ${capabilities.sdkInt})", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (capabilities.missingPermissions.isEmpty()) {
                            Text("All required runtime permissions granted.", style = MaterialTheme.typography.bodyMedium, color = EmeraldTertiary)
                        } else {
                            capabilities.missingPermissions.forEach { perm ->
                                Text("• ${CompatibilityInspector.permissionFriendlyName(perm)}", style = MaterialTheme.typography.bodyMedium, color = AmberWarning)
                            }
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = { onRequestPermissions(capabilities.missingPermissions) },
                                modifier = Modifier.fillMaxWidth().testTag("grant_permissions_button"),
                            ) {
                                Text("Grant Missing Permissions")
                            }
                        }
                    }
                }
            }

            // Engine Tuning
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Engine Tuning", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = nameDraft,
                                onValueChange = { nameDraft = it },
                                label = { Text("Device Alias") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("device_name_input"),
                            )
                            Button(onClick = { onSaveDeviceName(nameDraft) }, modifier = Modifier.testTag("save_device_name_button")) {
                                Text("Save")
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Parallel TCP Streams (files ≥ 8 MB)", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2, 3, 4).forEach { count ->
                                FilterChip(
                                    selected = settings.parallelStreams == count,
                                    onClick = { onSelectParallelStreams(count) },
                                    label = { Text("${count}×") },
                                    modifier = Modifier.testTag("stream_chip_$count"),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Verify SHA-256 on Receive", style = MaterialTheme.typography.labelLarge)
                                Text("Integrity check after stripe reassembly", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = settings.verifySha256, onCheckedChange = onToggleSha256, modifier = Modifier.testTag("sha256_switch"))
                        }
                    }
                }
            }

            // OBB Placement Note
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = AmberWarning.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.35f)),
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Info, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("OBB Placement (API ${capabilities.sdkInt})", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(ObbTransferHelper.getObbPlacementGuidance(capabilities.sdkInt), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            item {
                SectionHeader(title = "API 21–37 Compatibility", subtitle = "Version-specific behaviors & platform limits")
            }
            items(capabilities.compatibilityMatrix) { entry ->
                CompatibilityCard(entry = entry)
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun CompactTransportCard(
    snapshot: TransportSnapshot,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isConnected = snapshot.state is TransportState.Connected
    val isError = snapshot.state is TransportState.Error || snapshot.state is TransportState.PermissionRequired
    val borderColor = when {
        isConnected -> EmeraldTertiary
        snapshot.enabled -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    }
    val detail = when (val st = snapshot.state) {
        TransportState.Disabled -> "Tap to enable"
        TransportState.Unavailable -> "Unsupported"
        TransportState.Starting -> "Starting…"
        is TransportState.PermissionRequired -> "Needs permission"
        is TransportState.Ready -> st.detail
        is TransportState.Connected -> st.peerLabel
        is TransportState.Error -> st.message
    }

    Surface(
        modifier = modifier
            .testTag("transport_card_${snapshot.id.name.lowercase()}")
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = snapshot.available, onClick = onToggle),
        shape = MaterialTheme.shapes.medium,
        color = if (snapshot.enabled) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (snapshot.enabled) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Icon(snapshot.id.icon(), contentDescription = snapshot.id.displayName, tint = if (isConnected) EmeraldTertiary else if (isError) AmberWarning else if (snapshot.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                MonoBadge(if (snapshot.enabled) "ON" else "OFF")
            }
            Spacer(Modifier.height(6.dp))
            Text(snapshot.id.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (isError) AmberWarning else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MoreHistoryRow(
    job: TransferJob,
    onExportObb: () -> Unit,
    onOpen: () -> Unit,
) {
    val ok = job.status == TransferStatus.COMPLETED
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = ok && job.direction == TransferDirection.RECEIVE, onClick = onOpen),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (ok) EmeraldTertiary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.errorContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, contentDescription = null, tint = if (ok) EmeraldTertiary else MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(job.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${job.direction.name} · ${formatBytes(job.totalBytes)} · ${job.bandLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MonoBadge(job.kind.label.uppercase())
            }
            if (job.kind == TransferItemKind.OBB && job.direction == TransferDirection.RECEIVE && ok) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onExportObb) { Text("Copy OBB via SAF") }
                }
            }
        }
    }
}

@Composable
private fun TelemetryMiniCard(label: String, value: String, ok: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, color = if (ok) EmeraldTertiary else AmberWarning, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun CompatibilityCard(entry: CompatibilityEntry) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                MonoBadge(text = entry.apiRange)
                Icon(
                    imageVector = if (entry.supportedOnThisDevice) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = if (entry.supportedOnThisDevice) EmeraldTertiary else AmberWarning,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(entry.feature, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(entry.behavior, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!entry.limitation.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text("Limit: ${entry.limitation}", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
            }
        }
    }
}
