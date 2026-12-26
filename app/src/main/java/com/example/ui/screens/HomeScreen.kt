package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.transfer.http.HttpHostState
import com.example.transfer.model.OutgoingItem
import com.example.transfer.model.PeerEndpoint
import com.example.transfer.model.TransferDirection
import com.example.transfer.model.TransferJob
import com.example.transfer.model.TransferStatus
import com.example.transfer.model.WifiBand
import com.example.transfer.qr.QrCodec
import com.example.transfer.transport.NearbyDevice
import com.example.ui.components.MonoBadge
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.components.formatSpeed
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldTertiary
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

enum class HomeSubPage { ROOT, SEND, RECEIVE, HTTP_HOST }

@Composable
fun HomeScreen(
    deviceName: String,
    hostIp: String,
    isWifiOn: Boolean,
    autoSelectedBand: WifiBand,
    pairingUri: String,
    httpState: HttpHostState,
    pairedPeers: List<PeerEndpoint>,
    selectedPeerId: String?,
    nearbyDevices: List<NearbyDevice>,
    isScanningNearby: Boolean,
    stagedItems: List<OutgoingItem>,
    activeJobs: List<TransferJob>,
    isServiceRunning: Boolean,
    onEnsureWifiOn: () -> Unit,
    onStartNearbyScan: () -> Unit,
    onStopNearbyScan: () -> Unit,
    onConnectNearbyDevice: (NearbyDevice) -> Unit,
    onConnectPeer: (PeerEndpoint) -> Unit,
    onSubmitPairingInput: (String) -> Unit,
    onStartReceiveMode: () -> Unit,
    onPickFilesForSend: () -> Unit,
    onPickMediaForSend: () -> Unit,
    onPickFolderForSend: () -> Unit,
    onPickObbForSend: () -> Unit,
    onRemoveStagedItem: (String) -> Unit,
    onClearStaged: () -> Unit,
    onSendStaged: () -> Unit,
    onStartHttpHost: () -> Unit,
    onStopHttpHost: () -> Unit,
    onPickFilesForHttp: () -> Unit,
    onPickFolderForHttp: () -> Unit,
    onRemoveHttpItem: (String) -> Unit,
    onClearHttpItems: () -> Unit,
    onCancelJob: (String) -> Unit,
) {
    var subPage by rememberSaveable { mutableStateOf(HomeSubPage.ROOT) }
    val selectedPeer = pairedPeers.firstOrNull { it.deviceId == selectedPeerId } ?: pairedPeers.firstOrNull()

    BackHandler(enabled = subPage != HomeSubPage.ROOT) {
        if (subPage == HomeSubPage.SEND) onStopNearbyScan()
        subPage = HomeSubPage.ROOT
    }

    when (subPage) {
        HomeSubPage.ROOT -> ShareItHomeRoot(
            isWifiOn = isWifiOn,
            httpRunning = httpState.isRunning,
            httpUrl = httpState.url,
            onEnableWifi = onEnsureWifiOn,
            onClickSend = {
                onEnsureWifiOn()
                subPage = HomeSubPage.SEND
            },
            onClickReceive = {
                onStartReceiveMode()
                subPage = HomeSubPage.RECEIVE
            },
            onClickHttpHost = {
                onEnsureWifiOn()
                if (!httpState.isRunning) onStartHttpHost()
                subPage = HomeSubPage.HTTP_HOST
            },
        )

        HomeSubPage.SEND -> SendTwoStepScreen(
            connectedPeer = selectedPeer,
            autoBand = autoSelectedBand,
            pairedPeers = pairedPeers,
            nearbyDevices = nearbyDevices,
            isScanningNearby = isScanningNearby,
            stagedItems = stagedItems,
            sendingJobs = activeJobs.filter { it.direction == TransferDirection.SEND },
            onBack = {
                onStopNearbyScan()
                subPage = HomeSubPage.ROOT
            },
            onStartNearbyScan = onStartNearbyScan,
            onStopNearbyScan = onStopNearbyScan,
            onConnectNearby = onConnectNearbyDevice,
            onConnectSavedPeer = onConnectPeer,
            onQrScannedOrManual = onSubmitPairingInput,
            onPickFiles = onPickFilesForSend,
            onPickMedia = onPickMediaForSend,
            onPickFolder = onPickFolderForSend,
            onPickObb = onPickObbForSend,
            onRemoveStaged = onRemoveStagedItem,
            onClearStaged = onClearStaged,
            onSendNow = onSendStaged,
            onCancelJob = onCancelJob,
        )

        HomeSubPage.RECEIVE -> ReceiveSimpleScreen(
            deviceName = deviceName,
            hostIp = hostIp,
            bandLabel = autoSelectedBand.shortLabel,
            pairingUri = pairingUri,
            isListening = isServiceRunning,
            incomingJobs = activeJobs.filter { it.direction == TransferDirection.RECEIVE },
            onBack = { subPage = HomeSubPage.ROOT },
            onCancelJob = onCancelJob,
        )

        HomeSubPage.HTTP_HOST -> HttpHostSimpleScreen(
            httpState = httpState,
            onBack = { subPage = HomeSubPage.ROOT },
            onStart = onStartHttpHost,
            onStop = onStopHttpHost,
            onAddFiles = onPickFilesForHttp,
            onAddFolder = onPickFolderForHttp,
            onRemoveItem = onRemoveHttpItem,
            onClearItems = onClearHttpItems,
        )
    }
}

@Composable
private fun ShareItHomeRoot(
    isWifiOn: Boolean,
    httpRunning: Boolean,
    httpUrl: String,
    onEnableWifi: () -> Unit,
    onClickSend: () -> Unit,
    onClickReceive: () -> Unit,
    onClickHttpHost: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!isWifiOn) {
                Surface(
                    modifier = Modifier
                        .padding(bottom = 20.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onEnableWifi)
                        .testTag("wifi_off_chip"),
                    shape = RoundedCornerShape(999.dp),
                    color = AmberWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.4f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Wi-Fi off — tap to enable", style = MaterialTheme.typography.labelLarge, color = AmberWarning)
                    }
                }
            }

            // Two BIG side-by-side buttons: Send & Receive
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                BigActionTile(
                    label = "Send",
                    icon = Icons.Rounded.ArrowUpward,
                    gradientColors = listOf(Color(0xFF1D74F5), Color(0xFF0B46B5)),
                    testTag = "home_send_button",
                    onClick = onClickSend,
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(0.92f),
                )
                BigActionTile(
                    label = "Receive",
                    icon = Icons.Rounded.ArrowDownward,
                    gradientColors = listOf(Color(0xFF10B981), Color(0xFF047857)),
                    testTag = "home_receive_button",
                    onClick = onClickReceive,
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(0.92f),
                )
            }

            Spacer(Modifier.height(18.dp))

            // Third button underneath: HTTP Host
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .testTag("home_http_host_button")
                    .clip(RoundedCornerShape(28.dp))
                    .clickable(onClick = onClickHttpHost),
                shape = RoundedCornerShape(28.dp),
                color = Color.Transparent,
                shadowElevation = 6.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color(0xFF0891B2), Color(0xFF0E7490), Color(0xFF111A2C)),
                            ),
                        )
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Language, contentDescription = "HTTP Host", tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                            Spacer(Modifier.width(18.dp))
                            Column {
                                Text(
                                    text = "HTTP Host",
                                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                )
                                Text(
                                    text = if (httpRunning) httpUrl else "Browser & QR",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (httpRunning) {
                            MonoBadge(
                                text = "ON",
                                containerColor = Color(0xFF34D399).copy(alpha = 0.28f),
                                contentColor = Color(0xFFA7F3D0),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigActionTile(
    label: String,
    icon: ImageVector,
    gradientColors: List<Color>,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .testTag(testTag)
            .clip(RoundedCornerShape(32.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(32.dp),
        color = Color.Transparent,
        shadowElevation = 8.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(gradientColors))
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(40.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
                    color = Color.White,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SendTwoStepScreen(
    connectedPeer: PeerEndpoint?,
    autoBand: WifiBand,
    pairedPeers: List<PeerEndpoint>,
    nearbyDevices: List<NearbyDevice>,
    isScanningNearby: Boolean,
    stagedItems: List<OutgoingItem>,
    sendingJobs: List<TransferJob>,
    onBack: () -> Unit,
    onStartNearbyScan: () -> Unit,
    onStopNearbyScan: () -> Unit,
    onConnectNearby: (NearbyDevice) -> Unit,
    onConnectSavedPeer: (PeerEndpoint) -> Unit,
    onQrScannedOrManual: (String) -> Unit,
    onPickFiles: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFolder: () -> Unit,
    onPickObb: () -> Unit,
    onRemoveStaged: (String) -> Unit,
    onClearStaged: () -> Unit,
    onSendNow: () -> Unit,
    onCancelJob: (String) -> Unit,
) {
    var forceReconnect by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var connectMode by remember { mutableIntStateOf(0) } // 0 = Scan QR, 1 = Nearby (No Camera)
    var ipInput by remember { mutableStateOf("") }

    val showConnectStep = connectedPeer == null || forceReconnect

    if (showAddSheet) {
        ModalBottomSheet(onDismissRequest = { showAddSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Add to Send", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                SheetPickerRow("Files & APKs", Icons.Rounded.Description, MaterialTheme.colorScheme.primary) {
                    showAddSheet = false
                    onPickFiles()
                }
                SheetPickerRow("Photos & Videos", Icons.Rounded.Image, MaterialTheme.colorScheme.secondary) {
                    showAddSheet = false
                    onPickMedia()
                }
                SheetPickerRow("Folder", Icons.Rounded.FolderOpen, EmeraldTertiary) {
                    showAddSheet = false
                    onPickFolder()
                }
                SheetPickerRow("Game OBB", Icons.Rounded.SportsEsports, AmberWarning) {
                    showAddSheet = false
                    onPickObb()
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SimpleSubHeader(
                    title = if (showConnectStep) "Connect Receiver" else "Send Files",
                    onBack = onBack,
                    trailing = {
                        if (!showConnectStep) {
                            TextButton(onClick = { forceReconnect = true }) {
                                Text("Change")
                            }
                        }
                    },
                )
            }

            if (showConnectStep) {
                // STEP 1: Connect first (QR or Nearby without camera)
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilterChip(
                            selected = connectMode == 0,
                            onClick = {
                                connectMode = 0
                                onStopNearbyScan()
                            },
                            leadingIcon = { Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            label = { Text("Scan QR") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("send_mode_qr"),
                        )
                        FilterChip(
                            selected = connectMode == 1,
                            onClick = {
                                connectMode = 1
                                onStartNearbyScan()
                            },
                            leadingIcon = { Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            label = { Text("Nearby") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("send_mode_nearby"),
                        )
                    }
                }

                if (connectMode == 0) {
                    item {
                        SimpleCameraScanner { decoded ->
                            onQrScannedOrManual(decoded)
                            forceReconnect = false
                        }
                    }
                } else {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isScanningNearby) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(10.dp))
                                        }
                                        Text(
                                            text = if (isScanningNearby) "Scanning nearby…" else "Nearby Devices",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                    TextButton(
                                        onClick = { if (isScanningNearby) onStopNearbyScan() else onStartNearbyScan() },
                                        modifier = Modifier.testTag("nearby_scan_toggle"),
                                    ) {
                                        Text(if (isScanningNearby) "Stop" else "Scan")
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                if (nearbyDevices.isEmpty()) {
                                    Text(
                                        "Open Receive on the other phone, then tap it here.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    nearbyDevices.forEach { dev ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(MaterialTheme.shapes.small)
                                                .clickable {
                                                    onConnectNearby(dev)
                                                    forceReconnect = false
                                                }
                                                .padding(vertical = 10.dp, horizontal = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Rounded.Devices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(dev.name, style = MaterialTheme.typography.titleMedium)
                                                Text(dev.source.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            MonoBadge(if (dev.supports5Ghz) "5 GHz" else "2.4 GHz")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Manual IP input fallback
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = ipInput,
                                onValueChange = { ipInput = it },
                                placeholder = { Text("IP address (e.g. 192.168.49.1)") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("send_manual_ip_input"),
                            )
                            Button(
                                onClick = {
                                    if (ipInput.isNotBlank()) {
                                        onQrScannedOrManual(ipInput)
                                        ipInput = ""
                                        forceReconnect = false
                                    }
                                },
                                modifier = Modifier.testTag("send_manual_ip_button"),
                            ) {
                                Text("Go")
                            }
                        }
                    }
                }

                if (pairedPeers.isNotEmpty()) {
                    item {
                        Text(
                            "Recent Devices",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(pairedPeers, key = { it.deviceId }) { peer ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    onConnectSavedPeer(peer)
                                    forceReconnect = false
                                },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Devices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Text(peer.deviceName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                StatusPill(label = if (peer.connected) "READY" else "TAP", active = peer.connected)
                            }
                        }
                    }
                }
            } else {
                // STEP 2: Connected! Simple "Add Files" button + queue + "Send"
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = EmeraldTertiary.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, EmeraldTertiary.copy(alpha = 0.4f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = EmeraldTertiary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = connectedPeer.deviceName,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            MonoBadge(
                                text = autoBand.shortLabel,
                                containerColor = EmeraldTertiary.copy(alpha = 0.2f),
                                contentColor = EmeraldTertiary,
                            )
                        }
                    }
                }

                item {
                    Button(
                        onClick = { showAddSheet = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .testTag("add_files_button"),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add Files", style = MaterialTheme.typography.titleMedium)
                    }
                }

                if (stagedItems.isNotEmpty()) {
                    items(stagedItems, key = { it.id }) { item ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(formatBytes(item.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { onRemoveStaged(item.id) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(onClick = onClearStaged, modifier = Modifier.weight(0.4f)) {
                                Text("Clear")
                            }
                            Button(
                                onClick = onSendNow,
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldTertiary),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("send_now_button"),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Send ${stagedItems.size}")
                            }
                        }
                    }
                }

                if (sendingJobs.isNotEmpty()) {
                    items(sendingJobs, key = { it.id }) { job ->
                        SimpleProgressRow(job = job, onCancel = { onCancelJob(job.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiveSimpleScreen(
    deviceName: String,
    hostIp: String,
    bandLabel: String,
    pairingUri: String,
    isListening: Boolean,
    incomingJobs: List<TransferJob>,
    onBack: () -> Unit,
    onCancelJob: (String) -> Unit,
) {
    // High-contrast, low-density QR with huge pixels for weak cameras
    val qrBitmap = remember(pairingUri) {
        if (pairingUri.isNotBlank()) runCatching { QrCodec.generateQrBitmap(pairingUri, 720) }.getOrNull() else null
    }
    val pulse by rememberInfiniteTransition(label = "rcv").animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "pulse",
    )

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SimpleSubHeader(
                    title = "Receive",
                    onBack = onBack,
                    trailing = {
                        StatusPill(label = if (isListening) "READY" else "WAIT", active = isListening)
                    },
                )
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .scale(pulse)
                                .clip(CircleShape)
                                .background(EmeraldTertiary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Wifi, contentDescription = null, tint = EmeraldTertiary, modifier = Modifier.size(28.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(deviceName, style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "$hostIp · $bandLabel",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldTertiary,
                        )
                        Spacer(Modifier.height(18.dp))
                        // Extra large pure-white QR frame so bad cameras lock quickly
                        Box(
                            modifier = Modifier
                                .size(270.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.qr_code_desc),
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = Color.Black, modifier = Modifier.size(64.dp))
                            }
                        }
                    }
                }
            }

            if (incomingJobs.isNotEmpty()) {
                items(incomingJobs, key = { it.id }) { job ->
                    SimpleProgressRow(job = job, onCancel = { onCancelJob(job.id) })
                }
            }
        }
    }
}

@Composable
private fun HttpHostSimpleScreen(
    httpState: HttpHostState,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onRemoveItem: (String) -> Unit,
    onClearItems: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    val qrBitmap = remember(httpState.url) {
        if (httpState.url.isNotBlank()) runCatching { QrCodec.generateQrBitmap(httpState.url, 720) }.getOrNull() else null
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SimpleSubHeader(
                    title = "HTTP Host",
                    onBack = onBack,
                    trailing = {
                        StatusPill(label = if (httpState.isRunning) "ON" else "OFF", active = httpState.isRunning)
                    },
                )
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.5.dp,
                        if (httpState.isRunning) Color(0xFF0891B2) else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(260.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.http_qr_desc),
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = httpState.url,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = MaterialTheme.typography.labelMedium.fontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "IP ${httpState.hostIp}  ·  Port ${httpState.port}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("HTTP URL", httpState.url))
                                    copied = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("http_copy_url_button"),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (copied) "Copied" else "Copy")
                            }
                            Button(
                                onClick = if (httpState.isRunning) onStop else onStart,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (httpState.isRunning) Color(0xFFDC2626) else Color(0xFF0891B2),
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("http_toggle_server_button"),
                            ) {
                                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (httpState.isRunning) "Stop" else "Start")
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onAddFiles,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("http_add_files_button"),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Files")
                    }
                    OutlinedButton(
                        onClick = onAddFolder,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("http_add_folder_button"),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Folder")
                    }
                }
            }

            if (httpState.hostedItems.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${httpState.hostedItems.size} file(s)", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = onClearItems) { Text("Clear") }
                    }
                }
                items(httpState.hostedItems, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(formatBytes(item.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onRemoveItem(item.id) }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SimpleSubHeader(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("subpage_back_button")) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
        }
        Spacer(Modifier.width(4.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
private fun SheetPickerRow(
    title: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(14.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SimpleProgressRow(
    job: TransferJob,
    onCancel: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(job.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (job.status == TransferStatus.ACTIVE) {
                    Text(formatSpeed(job.speedBytesPerSec), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(job.status.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onCancel) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.error)
                }
            }
            LinearProgressIndicator(
                progress = { job.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${formatBytes(job.transferredBytes)} / ${formatBytes(job.totalBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SimpleCameraScanner(
    onCodeDetected: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCamera by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var fired by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCamera = granted
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = Color(0xFF0B1220),
    ) {
        if (!hasCamera) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = Color(0xFF22D3EE), modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(10.dp))
                Text("Camera needed to scan QR", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Spacer(Modifier.height(14.dp))
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                    Text("Allow Camera")
                }
            }
        } else {
            val exec = remember { Executors.newSingleThreadExecutor() }
            DisposableEffect(Unit) { onDispose { exec.shutdown() } }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(MaterialTheme.shapes.large),
            ) {
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val future = ProcessCameraProvider.getInstance(ctx)
                        future.addListener({
                            val provider = future.get()
                            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(exec) { proxy ->
                                if (!fired) {
                                    proxy.planes.firstOrNull()?.let { plane ->
                                        val buf = plane.buffer
                                        val data = ByteArray(buf.remaining())
                                        buf.get(data)
                                        val decoded = QrCodec.decodeFromYuvPlane(data, proxy.width, proxy.height)
                                        if (!decoded.isNullOrBlank()) {
                                            fired = true
                                            ContextCompat.getMainExecutor(ctx).execute { onCodeDetected(decoded) }
                                        }
                                    }
                                }
                                proxy.close()
                            }
                            runCatching {
                                provider.unbindAll()
                                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
