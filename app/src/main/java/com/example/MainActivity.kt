package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.transfer.storage.ObbTransferHelper
import com.example.ui.ShareBoxViewModel
import com.example.ui.components.StatusPill
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PairScreen
import com.example.ui.screens.SystemScreen
import com.example.ui.theme.ShareBoxTheme

enum class ShareBoxTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    HOME(R.string.nav_transfers, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    PAIR(R.string.nav_pair, Icons.Filled.QrCode2, Icons.Outlined.QrCode2, "nav_pair"),
    CHAT(R.string.nav_chat, Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat, "nav_chat"),
    MORE(R.string.nav_system, Icons.Filled.Tune, Icons.Outlined.Tune, "nav_more"),
}

class MainActivity : ComponentActivity() {

    private val viewModel: ShareBoxViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLinkIntent(intent)

        setContent {
            ShareBoxTheme {
                ShareBoxRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLinkIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshDeviceState()
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("sharebox", ignoreCase = true) && data.host.equals("pair", ignoreCase = true)) {
            viewModel.handleScannedOrEnteredPairing(data.toString())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareBoxRoot(viewModel: ShareBoxViewModel) {
    var currentTab by rememberSaveable { mutableStateOf(ShareBoxTab.HOME) }
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val transports by viewModel.transports.collectAsStateWithLifecycle()
    val activeJobs by viewModel.activeJobs.collectAsStateWithLifecycle()
    val historyRecords by viewModel.historyRecords.collectAsStateWithLifecycle()
    val isServiceRunning by viewModel.isServiceRunning.collectAsStateWithLifecycle()
    val isPaused by viewModel.isPaused.collectAsStateWithLifecycle()
    val pairedPeers by viewModel.pairedPeers.collectAsStateWithLifecycle()
    val selectedPeerId by viewModel.selectedPeerId.collectAsStateWithLifecycle()
    val stagedItems by viewModel.stagedOutgoing.collectAsStateWithLifecycle()
    val messages by viewModel.allChatMessages.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val pairingUri by viewModel.pairingUri.collectAsStateWithLifecycle()
    val httpHostState by viewModel.httpHostState.collectAsStateWithLifecycle()
    val nearbyDevices by viewModel.nearbyDevices.collectAsStateWithLifecycle()
    val isScanningNearby by viewModel.isScanningNearby.collectAsStateWithLifecycle()
    val isWifiOn by viewModel.isWifiOn.collectAsStateWithLifecycle()
    val autoBand by viewModel.autoSelectedBand.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val pendingObbExport by viewModel.pendingObbExportJob.collectAsStateWithLifecycle()

    BackHandler(enabled = currentTab != ShareBoxTab.HOME) {
        currentTab = ShareBoxTab.HOME
    }

    LaunchedEffect(toastMessage) {
        toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(
                message = msg.text,
                duration = SnackbarDuration.Short,
            )
            viewModel.dismissToast()
        }
    }

    // Send pickers
    val sendFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.stageDocumentUris(uris)
            currentTab = ShareBoxTab.HOME
        }
    }

    val sendMediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.stageDocumentUris(uris)
            currentTab = ShareBoxTab.HOME
        }
    }

    val sendFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        uri?.let {
            viewModel.stageFolderTree(it)
            currentTab = ShareBoxTab.HOME
        }
    }

    // HTTP Host pickers
    val httpFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addHttpHostedUris(uris)
        }
    }

    val httpFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        uri?.let { viewModel.addHttpHostedFolder(it) }
    }

    val obbExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        result.data?.data?.let { treeUri ->
            viewModel.completeObbExport(treeUri)
        }
    }

    LaunchedEffect(pendingObbExport) {
        pendingObbExport?.let { job ->
            obbExportLauncher.launch(ObbTransferHelper.createObbTreePickerIntent(job.obbPackageName))
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshDeviceState()
    }

    val primaryHostIp = remember(capabilities.localIpv4Addresses) {
        capabilities.localIpv4Addresses.firstOrNull()?.substringAfter(": ") ?: "0.0.0.0"
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.navigationBars,
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data -> Snackbar(snackbarData = data) }
            },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SwapHoriz,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    },
                    actions = {
                        if (httpHostState.isRunning || isServiceRunning) {
                            StatusPill(
                                label = if (httpHostState.isRunning) "HTTP :${httpHostState.port}" else "READY",
                                active = true,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                        }
                    },
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(windowInsets = WindowInsets.navigationBars) {
                        ShareBoxTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        Spacer(Modifier.weight(1f))
                        ShareBoxTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag("${tab.testTag}_rail"),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (currentTab) {
                        ShareBoxTab.HOME -> HomeScreen(
                            deviceName = settings.deviceName,
                            hostIp = primaryHostIp,
                            isWifiOn = isWifiOn,
                            autoSelectedBand = autoBand,
                            pairingUri = pairingUri,
                            httpState = httpHostState,
                            pairedPeers = pairedPeers,
                            selectedPeerId = selectedPeerId,
                            nearbyDevices = nearbyDevices,
                            isScanningNearby = isScanningNearby,
                            stagedItems = stagedItems,
                            activeJobs = activeJobs,
                            isServiceRunning = isServiceRunning,
                            onEnsureWifiOn = viewModel::ensureWifiOn,
                            onStartNearbyScan = viewModel::startNearbyScan,
                            onStopNearbyScan = viewModel::stopNearbyScan,
                            onConnectNearbyDevice = viewModel::connectToNearbyDevice,
                            onConnectPeer = viewModel::connectToPeer,
                            onSubmitPairingInput = viewModel::handleScannedOrEnteredPairing,
                            onStartReceiveMode = viewModel::beginReceiveMode,
                            onPickFilesForSend = { sendFilePicker.launch(arrayOf("*/*")) },
                            onPickMediaForSend = {
                                sendMediaPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                                )
                            },
                            onPickFolderForSend = { sendFolderPicker.launch(null) },
                            onPickObbForSend = {
                                sendFilePicker.launch(
                                    arrayOf("application/octet-stream", "application/vnd.android.package-archive", "*/*"),
                                )
                            },
                            onRemoveStagedItem = viewModel::removeStagedItem,
                            onClearStaged = viewModel::clearStagedItems,
                            onSendStaged = viewModel::sendStagedToSelectedPeer,
                            onStartHttpHost = viewModel::startHttpHost,
                            onStopHttpHost = viewModel::stopHttpHost,
                            onPickFilesForHttp = { httpFilePicker.launch(arrayOf("*/*")) },
                            onPickFolderForHttp = { httpFolderPicker.launch(null) },
                            onRemoveHttpItem = viewModel::removeHttpHostedItem,
                            onClearHttpItems = viewModel::clearHttpHostedItems,
                            onCancelJob = viewModel::cancelJob,
                        )

                        ShareBoxTab.PAIR -> PairScreen(
                            deviceName = settings.deviceName,
                            hostIp = primaryHostIp,
                            pairingUri = pairingUri,
                            pairedPeers = pairedPeers,
                            selectedPeerId = selectedPeerId,
                            onRotateToken = viewModel::rotatePairingToken,
                            onSubmitPairingInput = viewModel::handleScannedOrEnteredPairing,
                            onConnectPeer = viewModel::connectToPeer,
                            onOpenChatWithPeer = { peer ->
                                viewModel.selectPeer(peer.deviceId)
                                currentTab = ShareBoxTab.CHAT
                            },
                            onRemovePeer = viewModel::removePeer,
                        )

                        ShareBoxTab.CHAT -> ChatScreen(
                            pairedPeers = pairedPeers,
                            selectedPeerId = selectedPeerId,
                            allMessages = messages,
                            onSelectPeer = viewModel::selectPeer,
                            onSendMessage = viewModel::sendChatMessage,
                            onAttachFile = { sendFilePicker.launch(arrayOf("*/*")) },
                            onGoToPair = { currentTab = ShareBoxTab.PAIR },
                        )

                        ShareBoxTab.MORE -> SystemScreen(
                            settings = settings,
                            capabilities = capabilities,
                            transports = transports,
                            isServiceRunning = isServiceRunning,
                            isPaused = isPaused,
                            historyRecords = historyRecords,
                            onToggleService = viewModel::toggleForegroundService,
                            onTogglePause = viewModel::togglePause,
                            onToggleTransport = viewModel::toggleTransport,
                            onSelectBand = viewModel::selectWifiBand,
                            onExportObb = viewModel::beginObbExport,
                            onOpenFile = viewModel::openReceivedFile,
                            onClearHistory = viewModel::clearHistory,
                            onRefresh = viewModel::refreshDeviceState,
                            onRequestPermissions = { missing ->
                                permissionLauncher.launch(missing.toTypedArray())
                            },
                            onOpenBatterySettings = viewModel::openBatteryOptimizationSettings,
                            onSaveDeviceName = viewModel::setDeviceName,
                            onSelectParallelStreams = viewModel::setParallelStreams,
                            onToggleSha256 = viewModel::setVerifySha256,
                        )
                    }
                }
            }
        }
    }
}
