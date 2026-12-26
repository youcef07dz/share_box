package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.example.R
import com.example.transfer.http.HttpHostState
import com.example.transfer.model.OutgoingItem
import com.example.transfer.model.PeerEndpoint
import com.example.transfer.model.TransferDirection
import com.example.transfer.model.TransferItemKind
import com.example.transfer.model.TransferJob
import com.example.transfer.model.TransferStatus
import com.example.transfer.qr.QrCodec
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.MonoBadge
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.components.formatSpeed
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldTertiary
import kotlinx.coroutines.delay

enum class HomeSubPage { ROOT, SEND, RECEIVE, HTTP_HOST }

@Composable
fun HomeScreen(
    deviceName: String,
    hostIp: String,
    pairingUri: String,
    httpState: HttpHostState,
    pairedPeers: List<PeerEndpoint>,
    selectedPeerId: String?,
    stagedItems: List<OutgoingItem>,
    activeJobs: List<TransferJob>,
    isServiceRunning: Boolean,
    onStartReceiveMode: () -> Unit,
    onPickFilesForSend: () -> Unit,
    onPickMediaForSend: () -> Unit,
    onPickFolderForSend: () -> Unit,
    onPickObbForSend: () -> Unit,
    onRemoveStagedItem: (String) -> Unit,
    onClearStaged: () -> Unit,
    onSendStaged: () -> Unit,
    onGoToPair: () -> Unit,
    onStartHttpHost: () -> Unit,
    onStopHttpHost: () -> Unit,
    onPickFilesForHttp: () -> Unit,
    onPickFolderForHttp: () -> Unit,
    onRemoveHttpItem: (String) -> Unit,
    onClearHttpItems: () -> Unit,
    onCancelJob: (String) -> Unit,
    onOpenMorePage: () -> Unit,
) {
    var subPage by rememberSaveable { mutableStateOf(HomeSubPage.ROOT) }

    // Automatically surface Send view if user stages items via external picker
    LaunchedEffect(stagedItems.size) {
        if (stagedItems.isNotEmpty() && subPage == HomeSubPage.ROOT) {
            subPage = HomeSubPage.SEND
        }
    }

    BackHandler(enabled = subPage != HomeSubPage.ROOT) {
        subPage = HomeSubPage.ROOT
    }

    when (subPage) {
        HomeSubPage.ROOT -> ShareItHomeRoot(
            httpRunning = httpState.isRunning,
            httpUrl = httpState.url,
            activeCount = activeJobs.count {
                it.status == TransferStatus.ACTIVE || it.status == TransferStatus.QUEUED
            },
            onClickSend = { subPage = HomeSubPage.SEND },
            onClickReceive = {
                onStartReceiveMode()
                subPage = HomeSubPage.RECEIVE
            },
            onClickHttpHost = {
                if (!httpState.isRunning) {
                    onStartHttpHost()
                }
                subPage = HomeSubPage.HTTP_HOST
            },
            onOpenMore = onOpenMorePage,
        )

        HomeSubPage.SEND -> SendSubScreen(
            pairedPeers = pairedPeers,
            selectedPeerId = selectedPeerId,
            stagedItems = stagedItems,
            activeJobs = activeJobs.filter { it.direction == TransferDirection.SEND },
            onBack = { subPage = HomeSubPage.ROOT },
            onPickFiles = onPickFilesForSend,
            onPickMedia = onPickMediaForSend,
            onPickFolder = onPickFolderForSend,
            onPickObb = onPickObbForSend,
            onRemoveStaged = onRemoveStagedItem,
            onClearStaged = onClearStaged,
            onSendNow = onSendStaged,
            onGoToPair = onGoToPair,
            onCancelJob = onCancelJob,
        )

        HomeSubPage.RECEIVE -> ReceiveSubScreen(
            deviceName = deviceName,
            hostIp = hostIp,
            pairingUri = pairingUri,
            isListening = isServiceRunning,
            incomingJobs = activeJobs.filter { it.direction == TransferDirection.RECEIVE },
            onBack = { subPage = HomeSubPage.ROOT },
            onCancelJob = onCancelJob,
        )

        HomeSubPage.HTTP_HOST -> HttpHostSubScreen(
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
    httpRunning: Boolean,
    httpUrl: String,
    activeCount: Int,
    onClickSend: () -> Unit,
    onClickReceive: () -> Unit,
    onClickHttpHost: () -> Unit,
    onOpenMore: () -> Unit,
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
            verticalArrangement = Arrangement.Center,
        ) {
            // Subtle minimal tagline
            if (activeCount > 0) {
                StatusPill(
                    label = "$activeCount active transfer(s)",
                    active = true,
                    modifier = Modifier.padding(bottom = 20.dp),
                )
            } else {
                Spacer(Modifier.height(12.dp))
            }

            // Two BIG side-by-side SHAREit-style buttons: SEND & RECEIVE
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

            // Third prominent button right underneath: HTTP HOST
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(106.dp)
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
                                colors = listOf(
                                    Color(0xFF0891B2),
                                    Color(0xFF0E7490),
                                    Color(0xFF111A2C),
                                ),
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Language,
                                    contentDescription = "HTTP Host",
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                            Spacer(Modifier.width(18.dp))
                            Column {
                                Text(
                                    text = "HTTP Host",
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = Color.White,
                                )
                                Text(
                                    text = if (httpRunning) httpUrl else "Share via browser & QR",
                                    style = if (httpRunning) MaterialTheme.typography.labelMedium
                                    else MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (httpRunning) {
                            MonoBadge(
                                text = "LIVE",
                                containerColor = Color(0xFF34D399).copy(alpha = 0.25f),
                                contentColor = Color(0xFFA7F3D0),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            // Quiet link to transports / diagnostics page
            TextButton(
                onClick = onOpenMore,
                modifier = Modifier.testTag("home_open_more_button"),
            ) {
                Text(
                    text = "Transports, Wi-Fi Band & Diagnostics →",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = Color.White,
                        modifier = Modifier.size(40.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun SubPageHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("subpage_back_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
            )
        }
        Spacer(Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}

@Composable
private fun SendSubScreen(
    pairedPeers: List<PeerEndpoint>,
    selectedPeerId: String?,
    stagedItems: List<OutgoingItem>,
    activeJobs: List<TransferJob>,
    onBack: () -> Unit,
    onPickFiles: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFolder: () -> Unit,
    onPickObb: () -> Unit,
    onRemoveStaged: (String) -> Unit,
    onClearStaged: () -> Unit,
    onSendNow: () -> Unit,
    onGoToPair: () -> Unit,
    onCancelJob: (String) -> Unit,
) {
    val target = pairedPeers.firstOrNull { it.deviceId == selectedPeerId } ?: pairedPeers.firstOrNull()

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SubPageHeader(
                    title = "Send",
                    subtitle = if (target != null) "To ${target.deviceName}" else "Pick content to share",
                    onBack = onBack,
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PickerTile("Files", "Any format", Icons.Rounded.Description, MaterialTheme.colorScheme.primary, "send_pick_files", onPickFiles, Modifier.weight(1f))
                    PickerTile("Media", "Photo Picker", Icons.Rounded.Image, MaterialTheme.colorScheme.secondary, "send_pick_media", onPickMedia, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PickerTile("Folder", "Keep tree", Icons.Rounded.FolderOpen, EmeraldTertiary, "send_pick_folder", onPickFolder, Modifier.weight(1f))
                    PickerTile("OBB / APK", "Game assets", Icons.Rounded.SportsEsports, AmberWarning, "send_pick_obb", onPickObb, Modifier.weight(1f))
                }
            }

            item {
                AnimatedVisibility(visible = stagedItems.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${stagedItems.size} item(s) · ${formatBytes(stagedItems.sumOf { it.sizeBytes })}",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                TextButton(onClick = onClearStaged) { Text("Clear") }
                            }
                            stagedItems.take(6).forEach { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    MonoBadge(item.kind.label.uppercase())
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.relativePath, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                        Text(formatBytes(item.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { onRemoveStaged(item.id) }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = if (target != null) onSendNow else onGoToPair,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("send_now_button"),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (target != null) "Send to ${target.deviceName}" else "Pair a Device First")
                            }
                        }
                    }
                }
            }

            if (activeJobs.isNotEmpty()) {
                item { SectionHeader(title = "Sending Now") }
                items(activeJobs, key = { it.id }) { job ->
                    CompactProgressRow(job = job, onCancel = { onCancelJob(job.id) })
                }
            }
        }
    }
}

@Composable
private fun ReceiveSubScreen(
    deviceName: String,
    hostIp: String,
    pairingUri: String,
    isListening: Boolean,
    incomingJobs: List<TransferJob>,
    onBack: () -> Unit,
    onCancelJob: (String) -> Unit,
) {
    val qrBitmap = remember(pairingUri) {
        if (pairingUri.isNotBlank()) runCatching { QrCodec.generateQrBitmap(pairingUri, 560) }.getOrNull() else null
    }
    val pulse by rememberInfiniteTransition(label = "radar").animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "pulse",
    )

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SubPageHeader(
                    title = "Receive",
                    subtitle = if (isListening) "Listening on $hostIp" else "Starting listener…",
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
                                .size(64.dp)
                                .scale(pulse)
                                .clip(CircleShape)
                                .background(EmeraldTertiary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = EmeraldTertiary,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(deviceName, style = MaterialTheme.typography.titleLarge)
                        Text(
                            "IP: $hostIp · Ports 45800 / 45801",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldTertiary,
                        )
                        Spacer(Modifier.height(18.dp))
                        Box(
                            modifier = Modifier
                                .size(220.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White)
                                .padding(10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.qr_code_desc),
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = Color(0xFF0B1220), modifier = Modifier.size(56.dp))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Ask the sender to scan this QR code or select this device in Share Box.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            if (incomingJobs.isNotEmpty()) {
                item { SectionHeader(title = "Receiving Now") }
                items(incomingJobs, key = { it.id }) { job ->
                    CompactProgressRow(job = job, onCancel = { onCancelJob(job.id) })
                }
            }
        }
    }
}

@Composable
private fun HttpHostSubScreen(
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

    val qrBitmap = remember(httpState.url, httpState.isRunning) {
        if (httpState.url.isNotBlank()) {
            runCatching { QrCodec.generateQrBitmap(httpState.url, 600) }.getOrNull()
        } else {
            null
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SubPageHeader(
                    title = "HTTP File Host",
                    subtitle = "Open this URL in any browser on the same Wi-Fi",
                    onBack = onBack,
                    trailing = {
                        StatusPill(
                            label = if (httpState.isRunning) "LIVE" else "OFF",
                            active = httpState.isRunning,
                        )
                    },
                )
            }

            // Big QR + IP + Port Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.5.dp,
                        if (httpState.isRunning) Color(0xFF0891B2)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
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
                                .size(230.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White)
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.http_qr_desc),
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.QrCode2,
                                    contentDescription = null,
                                    tint = Color(0xFF0B1220),
                                    modifier = Modifier.size(64.dp),
                                )
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        // Prominent URL readout
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                        ) {
                            Text(
                                text = httpState.url,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = MaterialTheme.typography.labelMedium.fontFamily,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        // Clear separate IP & Port tiles
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text("IP ADDRESS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(httpState.hostIp, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                }
                            }
                            Surface(
                                modifier = Modifier.weight(0.65f),
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text("PORT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${httpState.port}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Share Box HTTP URL", httpState.url))
                                    copied = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("http_copy_url_button"),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (copied) "Copied!" else "Copy URL")
                            }
                            Button(
                                onClick = if (httpState.isRunning) onStop else onStart,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (httpState.isRunning) Color(0xFFDC2626) else Color(0xFF0891B2),
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("http_toggle_server_button"),
                            ) {
                                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (httpState.isRunning) "Stop Host" else "Start Host")
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            Text("Files: ${httpState.hostedItems.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Hits: ${httpState.requestsServed}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Served: ${formatBytes(httpState.bytesServed)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        if (!httpState.lastError.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = httpState.lastError,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // Add Files / Folder to host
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
                        Text("Add Folder")
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Hosted Files",
                    subtitle = "Also supports browser uploads back to this phone",
                    trailing = {
                        if (httpState.hostedItems.isNotEmpty()) {
                            TextButton(onClick = onClearItems) { Text("Clear") }
                        }
                    },
                )
            }

            if (httpState.hostedItems.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Rounded.Language,
                        title = "No files hosted yet",
                        body = "Tap Add Files or Add Folder so any laptop or phone browser can download them via the QR code above.",
                    )
                }
            } else {
                items(httpState.hostedItems, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MonoBadge(item.kind.label.uppercase())
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${formatBytes(item.sizeBytes)} · ${item.relativePath}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onRemoveItem(item.id) }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove ${item.displayName}", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun PickerTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .testTag(testTag)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CompactProgressRow(
    job: TransferJob,
    onCancel: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(job.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(formatSpeed(job.speedBytesPerSec), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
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
