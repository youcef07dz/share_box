package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ShareBoxApp
import com.example.data.db.ChatMessageEntity
import com.example.data.db.PairedPeerEntity
import com.example.data.db.TransferRecordEntity
import com.example.data.prefs.ShareBoxSettings
import com.example.transfer.compat.CompatibilityInspector
import com.example.transfer.http.HttpHostState
import com.example.transfer.model.ChatPacket
import com.example.transfer.model.DeviceCapabilitiesSnapshot
import com.example.transfer.model.OutgoingItem
import com.example.transfer.model.PairingPayload
import com.example.transfer.model.PeerEndpoint
import com.example.transfer.model.TransferDirection
import com.example.transfer.model.TransferItemKind
import com.example.transfer.model.TransferJob
import com.example.transfer.model.TransferStatus
import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.WifiBand
import com.example.transfer.protocol.BinaryFrameProtocol
import com.example.transfer.qr.QrCodec
import com.example.transfer.service.ShareBoxService
import com.example.transfer.storage.FolderTransferHelper
import com.example.transfer.storage.ObbTransferHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class ShareBoxUiMessage(val text: String, val isError: Boolean = false)

class ShareBoxViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ShareBoxApp
    private val container = app.container
    private val transportManager = container.transportManager
    private val engine = container.transferEngine
    private val httpServer = container.httpFileServer
    private val db = container.database
    private val settingsStore = container.settingsStore

    val httpHostState: StateFlow<HttpHostState> = httpServer.state

    val settings: StateFlow<ShareBoxSettings> = settingsStore.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ShareBoxSettings(
                deviceId = "sb-init",
                deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".take(28),
                preferredBand = WifiBand.AUTO_DUAL,
                parallelStreams = 4,
                verifySha256 = true,
                keepServiceRunningInBg = true,
            ),
        )

    val transports: StateFlow<List<TransportSnapshot>> = transportManager.snapshots
    val activeJobs: StateFlow<List<TransferJob>> = engine.activeJobs
    val isServiceRunning: StateFlow<Boolean> = engine.isRunning
    val isPaused: StateFlow<Boolean> = engine.isPaused
    val totalSpeedBytesPerSec: StateFlow<Long> = engine.totalBytesPerSec
    val connectedPeerIds: StateFlow<Set<String>> = engine.connectedPeerIds

    val historyRecords: StateFlow<List<TransferJob>> = db.transferRecords().observeRecent()
        .map { rows -> rows.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pairedPeers: StateFlow<List<PeerEndpoint>> = combine(
        db.pairedPeers().observeAll(),
        engine.connectedPeerIds,
    ) { rows, onlineIds ->
        rows.map { row ->
            row.toModel(connected = row.deviceId in onlineIds)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allChatMessages: StateFlow<List<ChatPacket>> = db.chatMessages().observeAll()
        .map { rows -> rows.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedPeerId = MutableStateFlow<String?>(null)
    val selectedPeerId: StateFlow<String?> = _selectedPeerId.asStateFlow()

    private val _stagedOutgoing = MutableStateFlow<List<OutgoingItem>>(emptyList())
    val stagedOutgoing: StateFlow<List<OutgoingItem>> = _stagedOutgoing.asStateFlow()

    private val _capabilities = MutableStateFlow(CompatibilityInspector.inspect(app, transportManager))
    val capabilities: StateFlow<DeviceCapabilitiesSnapshot> = _capabilities.asStateFlow()

    private val _pairingUri = MutableStateFlow("")
    val pairingUri: StateFlow<String> = _pairingUri.asStateFlow()

    private val _toastMessage = MutableStateFlow<ShareBoxUiMessage?>(null)
    val toastMessage: StateFlow<ShareBoxUiMessage?> = _toastMessage.asStateFlow()

    private val _pendingObbExportJob = MutableStateFlow<TransferJob?>(null)
    val pendingObbExportJob: StateFlow<TransferJob?> = _pendingObbExportJob.asStateFlow()

    init {
        viewModelScope.launch {
            settingsStore.ensureDeviceId()
            settingsStore.settings.collect { s ->
                engine.localDeviceId = s.deviceId
                engine.localDeviceName = s.deviceName
                engine.parallelStreams = s.parallelStreams
                engine.verifySha256 = s.verifySha256
                transportManager.setPreferredBand(s.preferredBand)
                regeneratePairingUri(s)
            }
        }
        viewModelScope.launch {
            pairedPeers.collect { peers ->
                if (_selectedPeerId.value == null && peers.isNotEmpty()) {
                    _selectedPeerId.value = peers.first().deviceId
                }
            }
        }
        viewModelScope.launch {
            engine.lastError.collect { err ->
                if (!err.isNullOrBlank()) {
                    _toastMessage.value = ShareBoxUiMessage(err, isError = true)
                    engine.clearError()
                }
            }
        }
    }

    fun dismissToast() {
        _toastMessage.value = null
    }

    fun refreshDeviceState() {
        transportManager.refreshAll()
        httpServer.refreshHostIp()
        _capabilities.value = CompatibilityInspector.inspect(app, transportManager)
        regeneratePairingUri(settings.value)
    }

    fun startHttpHost() {
        viewModelScope.launch {
            if (!engine.isRunning.value) {
                ShareBoxService.start(app)
            }
            val result = withContext(Dispatchers.IO) { httpServer.start() }
            result.onSuccess { port ->
                val ip = httpServer.state.value.hostIp
                _toastMessage.value = ShareBoxUiMessage("HTTP Host live at http://$ip:$port")
            }.onFailure { err ->
                _toastMessage.value = ShareBoxUiMessage(err.message ?: "Failed to start HTTP host", isError = true)
            }
        }
    }

    fun stopHttpHost() {
        httpServer.stop()
        _toastMessage.value = ShareBoxUiMessage("HTTP Host stopped")
    }

    fun addHttpHostedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val inspected = uris.mapNotNull { FolderTransferHelper.inspectDocumentUri(app, it) }
            if (inspected.isNotEmpty()) {
                httpServer.addHostedItems(inspected)
                _toastMessage.value = ShareBoxUiMessage("Hosting ${inspected.size} item(s) over HTTP")
            }
        }
    }

    fun addHttpHostedFolder(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val items = FolderTransferHelper.enumerateFolderTree(app, treeUri)
            if (items.isEmpty()) {
                _toastMessage.value = ShareBoxUiMessage("Selected folder is empty", isError = true)
            } else {
                httpServer.addHostedItems(items)
                _toastMessage.value = ShareBoxUiMessage("Hosting ${items.size} file(s) from folder")
            }
        }
    }

    fun removeHttpHostedItem(id: String) = httpServer.removeHostedItem(id)

    fun clearHttpHostedItems() = httpServer.clearHostedItems()

    fun beginReceiveMode() {
        if (!engine.isRunning.value) {
            ShareBoxService.start(app)
        }
        viewModelScope.launch {
            transportManager.setTransportEnabled(TransportId.WIFI_DIRECT, true)
            refreshDeviceState()
        }
    }

    fun toggleForegroundService() {
        if (engine.isRunning.value) {
            ShareBoxService.stop(app)
            _toastMessage.value = ShareBoxUiMessage("Background transfer service stopped")
        } else {
            ShareBoxService.start(app)
            _toastMessage.value = ShareBoxUiMessage("Share Box service running — transfers survive screen off")
        }
    }

    fun toggleTransport(id: TransportId, enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !engine.isRunning.value) {
                ShareBoxService.start(app)
            }
            transportManager.setTransportEnabled(id, enabled)
            refreshDeviceState()
            if (id == TransportId.WIFI_DIRECT && enabled) {
                transportManager.wifiDirect.createGroupWithPreferredBand()
            }
        }
    }

    fun selectWifiBand(band: WifiBand) {
        viewModelScope.launch {
            settingsStore.setPreferredBand(band)
            transportManager.setPreferredBand(band)
            refreshDeviceState()
        }
    }

    fun setDeviceName(name: String) {
        viewModelScope.launch {
            settingsStore.setDeviceName(name)
            _toastMessage.value = ShareBoxUiMessage("Device name updated")
        }
    }

    fun setParallelStreams(count: Int) {
        viewModelScope.launch {
            settingsStore.setParallelStreams(count)
        }
    }

    fun setVerifySha256(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setVerifySha256(enabled)
        }
    }

    fun rotatePairingToken() {
        engine.sessionToken = UUID.randomUUID().toString().replace("-", "").take(16)
        regeneratePairingUri(settings.value)
        _toastMessage.value = ShareBoxUiMessage("Generated new QR pairing session")
    }

    private fun regeneratePairingUri(s: ShareBoxSettings) {
        val active = transportManager.activeTransportIds().ifEmpty {
            listOf(TransportId.WIFI_DIRECT, TransportId.WIFI_HOTSPOT)
        }
        val payload = PairingPayload(
            deviceId = s.deviceId,
            deviceName = s.deviceName,
            hostIp = transportManager.primaryHostIp(),
            controlPort = BinaryFrameProtocol.DEFAULT_CONTROL_PORT,
            dataPort = BinaryFrameProtocol.DEFAULT_DATA_PORT,
            sessionToken = engine.sessionToken,
            transports = active,
            preferredBand = s.preferredBand,
            hotspotSsid = transportManager.wifiHotspot.activeSsid.value,
            hotspotPassword = transportManager.wifiHotspot.activePassphrase.value,
            bluetoothAddress = transportManager.bluetooth.localAddressIfPermitted(),
        )
        _pairingUri.value = QrCodec.encodePairingUri(payload)
    }

    fun handleScannedOrEnteredPairing(raw: String) {
        viewModelScope.launch {
            val result = QrCodec.decodePairingUri(raw)
            result.onSuccess { payload ->
                val peer = PeerEndpoint(
                    deviceId = payload.deviceId,
                    deviceName = payload.deviceName,
                    hostIp = payload.hostIp,
                    controlPort = payload.controlPort,
                    dataPort = payload.dataPort,
                    sessionToken = payload.sessionToken,
                    transports = payload.transports,
                    activeBand = payload.preferredBand,
                    bluetoothAddress = payload.bluetoothAddress,
                )
                db.pairedPeers().upsert(peer.toEntity())
                _selectedPeerId.value = peer.deviceId
                _toastMessage.value = ShareBoxUiMessage("Paired with ${peer.deviceName} (${peer.hostIp})")

                val connectRes = withContext(Dispatchers.IO) {
                    engine.connectToPeer(peer)
                }
                connectRes.onSuccess {
                    _toastMessage.value = ShareBoxUiMessage("Connected live to ${peer.deviceName}")
                }.onFailure { err ->
                    _toastMessage.value = ShareBoxUiMessage(
                        "Saved ${peer.deviceName}. Direct link pending: ${err.message ?: "peer offline"}",
                        isError = false,
                    )
                }
            }.onFailure { err ->
                _toastMessage.value = ShareBoxUiMessage(
                    err.message ?: "Invalid QR pairing payload",
                    isError = true,
                )
            }
        }
    }

    fun connectToPeer(peer: PeerEndpoint) {
        viewModelScope.launch {
            _selectedPeerId.value = peer.deviceId
            val res = withContext(Dispatchers.IO) { engine.connectToPeer(peer) }
            res.onSuccess {
                _toastMessage.value = ShareBoxUiMessage("Connected to ${peer.deviceName}")
            }.onFailure { err ->
                _toastMessage.value = ShareBoxUiMessage("Could not connect: ${err.message}", isError = true)
            }
        }
    }

    fun removePeer(deviceId: String) {
        viewModelScope.launch {
            db.pairedPeers().deleteById(deviceId)
            if (_selectedPeerId.value == deviceId) {
                _selectedPeerId.value = null
            }
        }
    }

    fun selectPeer(deviceId: String) {
        _selectedPeerId.value = deviceId
    }

    fun stageDocumentUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val inspected = uris.mapNotNull { FolderTransferHelper.inspectDocumentUri(app, it) }
            if (inspected.isNotEmpty()) {
                _stagedOutgoing.value = _stagedOutgoing.value + inspected
                val obbCount = inspected.count { it.kind == TransferItemKind.OBB }
                val msg = if (obbCount > 0) {
                    "Staged ${inspected.size} item(s) including $obbCount game OBB asset(s)"
                } else {
                    "Staged ${inspected.size} item(s) ready to send"
                }
                _toastMessage.value = ShareBoxUiMessage(msg)
            }
        }
    }

    fun stageFolderTree(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val items = FolderTransferHelper.enumerateFolderTree(app, treeUri)
            if (items.isEmpty()) {
                _toastMessage.value = ShareBoxUiMessage("Selected folder is empty", isError = true)
            } else {
                _stagedOutgoing.value = _stagedOutgoing.value + items
                _toastMessage.value = ShareBoxUiMessage("Indexed ${items.size} file(s) preserving folder structure")
            }
        }
    }

    fun removeStagedItem(id: String) {
        _stagedOutgoing.value = _stagedOutgoing.value.filterNot { it.id == id }
    }

    fun clearStagedItems() {
        _stagedOutgoing.value = emptyList()
    }

    fun sendStagedToSelectedPeer() {
        val items = _stagedOutgoing.value
        if (items.isEmpty()) return
        val target = pairedPeers.value.firstOrNull { it.deviceId == _selectedPeerId.value }
            ?: pairedPeers.value.firstOrNull()
        if (target == null) {
            _toastMessage.value = ShareBoxUiMessage("Pair a device in the Pair tab first", isError = true)
            return
        }
        if (!engine.isRunning.value) {
            ShareBoxService.start(app)
        }
        engine.enqueueSendItems(target, items)
        _stagedOutgoing.value = emptyList()
        _toastMessage.value = ShareBoxUiMessage("Sending ${items.size} item(s) to ${target.deviceName}")
    }

    fun togglePause() = engine.togglePause()

    fun cancelJob(jobId: String) = engine.cancelJob(jobId)

    fun clearHistory() {
        viewModelScope.launch {
            db.transferRecords().clearAll()
            engine.clearFinishedActiveJobs()
            _toastMessage.value = ShareBoxUiMessage("Transfer history cleared")
        }
    }

    fun sendChatMessage(body: String) {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return
        val target = pairedPeers.value.firstOrNull { it.deviceId == _selectedPeerId.value }
            ?: pairedPeers.value.firstOrNull()
        if (target == null) {
            _toastMessage.value = ShareBoxUiMessage("Pair a device first to start chatting", isError = true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            engine.sendChatMessage(target, trimmed)
        }
    }

    fun beginObbExport(job: TransferJob) {
        _pendingObbExportJob.value = job
    }

    fun completeObbExport(destinationTreeUri: Uri) {
        val job = _pendingObbExportJob.value ?: return
        _pendingObbExportJob.value = null
        val path = job.localUriOrPath ?: return
        val file = File(path)
        if (!file.exists()) {
            _toastMessage.value = ShareBoxUiMessage("Staged OBB file not found on disk", isError = true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = ObbTransferHelper.copyStagedObbToTree(
                context = app,
                stagedFile = file,
                destinationTreeUri = destinationTreeUri,
                packageName = job.obbPackageName ?: "unknown_package",
            )
            res.onSuccess {
                _toastMessage.value = ShareBoxUiMessage("Copied ${file.name} to selected OBB destination")
            }.onFailure { err ->
                _toastMessage.value = ShareBoxUiMessage("OBB copy failed: ${err.message}", isError = true)
            }
        }
    }

    fun openReceivedFile(job: TransferJob) {
        val path = job.localUriOrPath ?: return
        val file = File(path)
        if (!file.exists()) {
            _toastMessage.value = ShareBoxUiMessage("File not available locally", isError = true)
            return
        }
        val mime = when {
            file.name.endsWith(".apk", true) -> "application/vnd.android.package-archive"
            file.name.endsWith(".obb", true) -> "application/octet-stream"
            else -> "*/*"
        }
        runCatching {
            app.startActivity(ObbTransferHelper.createShareFileIntent(app, file, mime))
        }.onFailure {
            _toastMessage.value = ShareBoxUiMessage("No system app available to open ${file.name}", isError = true)
        }
    }

    fun openBatteryOptimizationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        }.onFailure {
            runCatching {
                val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(fallback)
            }
        }
    }

    private fun TransferRecordEntity.toModel(): TransferJob = TransferJob(
        id = id,
        peerId = peerId,
        peerName = peerName,
        name = name,
        relativePath = relativePath,
        kind = runCatching { TransferItemKind.valueOf(kind) }.getOrDefault(TransferItemKind.FILE),
        direction = runCatching { TransferDirection.valueOf(direction) }.getOrDefault(TransferDirection.SEND),
        transportId = runCatching { TransportId.valueOf(transportId) }.getOrDefault(TransportId.WIFI_DIRECT),
        bandLabel = bandLabel,
        totalBytes = totalBytes,
        transferredBytes = transferredBytes,
        status = runCatching { TransferStatus.valueOf(status) }.getOrDefault(TransferStatus.COMPLETED),
        localUriOrPath = localUriOrPath,
        sha256Verified = sha256Verified,
        errorMessage = errorMessage,
        obbPackageName = obbPackageName,
        createdAtMs = createdAtMs,
        completedAtMs = completedAtMs,
    )

    private fun PairedPeerEntity.toModel(connected: Boolean): PeerEndpoint = PeerEndpoint(
        deviceId = deviceId,
        deviceName = deviceName,
        hostIp = hostIp,
        controlPort = controlPort,
        dataPort = dataPort,
        sessionToken = sessionToken,
        transports = transportsCsv.split(",").mapNotNull { name ->
            TransportId.entries.firstOrNull { it.name == name.trim() }
        }.ifEmpty { listOf(TransportId.WIFI_DIRECT) },
        activeBand = WifiBand.entries.firstOrNull { it.name == activeBand } ?: WifiBand.AUTO_DUAL,
        bluetoothAddress = bluetoothAddress,
        connected = connected,
        lastSeenMs = lastSeenMs,
    )

    private fun PeerEndpoint.toEntity(): PairedPeerEntity = PairedPeerEntity(
        deviceId = deviceId,
        deviceName = deviceName,
        hostIp = hostIp,
        controlPort = controlPort,
        dataPort = dataPort,
        sessionToken = sessionToken,
        transportsCsv = transports.joinToString(",") { it.name },
        activeBand = activeBand.name,
        bluetoothAddress = bluetoothAddress,
        lastSeenMs = lastSeenMs,
    )

    private fun ChatMessageEntity.toModel(): ChatPacket = ChatPacket(
        messageId = messageId,
        peerId = peerId,
        senderId = senderId,
        senderName = senderName,
        body = body,
        timestampMs = timestampMs,
        isOutgoing = isOutgoing,
        delivered = delivered,
        attachedFileName = attachedFileName,
    )
}
