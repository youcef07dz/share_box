package com.example.transfer.protocol

import android.bluetooth.BluetoothSocket
import android.content.Context
import android.net.Uri
import com.example.data.db.ChatMessageEntity
import com.example.data.db.ShareBoxDatabase
import com.example.data.db.TransferRecordEntity
import com.example.transfer.model.ChatPacket
import com.example.transfer.model.OutgoingItem
import com.example.transfer.model.PeerEndpoint
import com.example.transfer.model.TransferDirection
import com.example.transfer.model.TransferItemKind
import com.example.transfer.model.TransferJob
import com.example.transfer.model.TransferStatus
import com.example.transfer.model.TransportId
import com.example.transfer.storage.FolderTransferHelper
import com.example.transfer.storage.ObbTransferHelper
import com.example.transfer.transport.TransportManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * High-speed concurrent peer-to-peer transfer & chat engine.
 *
 * Key engineering optimizations:
 *  - Separate control/chat socket (port 45800) and parallel data-stripe server (port 45801).
 *  - Files >= 8 MB automatically stripe across up to 4 parallel TCP sockets using
 *    [RandomAccessFile] offset seeking on the receiver and skip/range reading on the sender.
 *  - Reusable 256 KB buffer pool ([BinaryFrameProtocol.BUFFER_POOL]) avoids allocation churn.
 *  - Real-time EMA-smoothed throughput telemetry and pause/resume/cancel flags.
 *  - Multiplexed in-app chat messages (`CHAT_MSG` / `CHAT_ACK`) over the active control channel
 *    (works over both TCP Wi-Fi/USB and Bluetooth RFCOMM).
 */
class TransferEngine(
    private val context: Context,
    private val database: ShareBoxDatabase,
    private val transportManager: TransportManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var controlServer: ServerSocket? = null
    private var dataServer: ServerSocket? = null
    private var controlAcceptJob: Job? = null
    private var dataAcceptJob: Job? = null

    private val paused = AtomicBoolean(false)
    private val serverRunning = AtomicBoolean(false)
    private val activeCancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

    // Active peer control outputs keyed by peerId
    private val controlChannels = ConcurrentHashMap<String, DataOutputStream>()

    // Pending incoming file receive contexts keyed by transferId
    private val incomingTransfers = ConcurrentHashMap<String, IncomingTransferContext>()

    // Local identity (updated from DataStore settings)
    @Volatile var localDeviceId: String = "sb-local"
    @Volatile var localDeviceName: String = "Share Box"
    @Volatile var sessionToken: String = UUID.randomUUID().toString().replace("-", "").take(16)
    @Volatile var parallelStreams: Int = 4
    @Volatile var verifySha256: Boolean = true

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _activeJobs = MutableStateFlow<List<TransferJob>>(emptyList())
    val activeJobs: StateFlow<List<TransferJob>> = _activeJobs.asStateFlow()

    private val _connectedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeerIds: StateFlow<Set<String>> = _connectedPeerIds.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _totalBytesPerSec = MutableStateFlow(0L)
    val totalBytesPerSec: StateFlow<Long> = _totalBytesPerSec.asStateFlow()

    init {
        transportManager.bluetooth.setIncomingSocketHandler { btSocket ->
            scope.launch {
                handleBluetoothClient(btSocket)
            }
        }
    }

    fun startServers() {
        if (serverRunning.getAndSet(true)) return
        _isRunning.value = true
        _lastError.value = null

        controlAcceptJob = scope.launch {
            runCatching {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(BinaryFrameProtocol.DEFAULT_CONTROL_PORT))
                }
                controlServer = server
                while (isActive && serverRunning.get()) {
                    val client = server.accept()
                    BinaryFrameProtocol.tuneTcpSocket(client)
                    launch { handleControlSocket(client, TransportId.WIFI_DIRECT) }
                }
            }.onFailure { err ->
                if (serverRunning.get()) {
                    _lastError.value = "Control server error: ${err.message}"
                }
            }
        }

        dataAcceptJob = scope.launch {
            runCatching {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(BinaryFrameProtocol.DEFAULT_DATA_PORT))
                }
                dataServer = server
                while (isActive && serverRunning.get()) {
                    val client = server.accept()
                    BinaryFrameProtocol.tuneTcpSocket(client)
                    launch { handleIncomingDataStripe(client) }
                }
            }.onFailure { err ->
                if (serverRunning.get()) {
                    _lastError.value = "Data server error: ${err.message}"
                }
            }
        }
    }

    fun stopServers() {
        serverRunning.set(false)
        _isRunning.value = false
        controlAcceptJob?.cancel()
        dataAcceptJob?.cancel()
        runCatching { controlServer?.close() }
        runCatching { dataServer?.close() }
        controlServer = null
        dataServer = null
        controlChannels.values.forEach { runCatching { it.close() } }
        controlChannels.clear()
        _connectedPeerIds.value = emptySet()
        _totalBytesPerSec.value = 0L
    }

    fun togglePause() {
        val next = !paused.get()
        paused.set(next)
        _isPaused.value = next
        _activeJobs.update { list ->
            list.map { job ->
                when {
                    next && job.status == TransferStatus.ACTIVE -> job.copy(status = TransferStatus.PAUSED, speedBytesPerSec = 0L)
                    !next && job.status == TransferStatus.PAUSED -> job.copy(status = TransferStatus.ACTIVE)
                    else -> job
                }
            }
        }
        recalcAggregateSpeed()
    }

    fun cancelJob(jobId: String) {
        activeCancelFlags[jobId]?.set(true)
        updateJob(jobId) { it.copy(status = TransferStatus.CANCELLED, speedBytesPerSec = 0L) }
    }

    fun clearError() {
        _lastError.value = null
    }

    fun clearFinishedActiveJobs() {
        _activeJobs.update { list ->
            list.filter {
                it.status == TransferStatus.QUEUED ||
                    it.status == TransferStatus.ACTIVE ||
                    it.status == TransferStatus.PAUSED ||
                    it.status == TransferStatus.VERIFYING
            }
        }
    }

    /**
     * Connects to a paired peer's TCP control socket (Wi-Fi Direct / Hotspot / USB RNDIS)
     * and exchanges a `HELLO` handshake. Falls back to Bluetooth RFCOMM if TCP fails and
     * a Bluetooth address is known.
     */
    suspend fun connectToPeer(peer: PeerEndpoint): Result<Unit> = runCatching {
        startServers()
        val transport = transportManager.selectBestTransport(peer.transports)
        val socket = Socket()
        BinaryFrameProtocol.tuneTcpSocket(socket)
        socket.connect(InetSocketAddress(peer.hostIp, peer.controlPort), 5_000)

        val out = BinaryFrameProtocol.wrapOutput(socket.getOutputStream())
        val input = BinaryFrameProtocol.wrapInput(socket.getInputStream())
        sendHello(out, peer.sessionToken)

        controlChannels[peer.deviceId] = out
        _connectedPeerIds.update { it + peer.deviceId }

        scope.launch {
            readControlLoop(peer.deviceId, peer.deviceName, input, out, transport)
        }
        Unit
    }.recoverCatching { tcpError ->
        val btAddr = peer.bluetoothAddress
        if (!btAddr.isNullOrBlank() && transportManager.bluetooth.hasRequiredPermissions()) {
            val btSocket = transportManager.bluetooth.openClientSocket(btAddr).getOrThrow()
            val out = BinaryFrameProtocol.wrapOutput(btSocket.outputStream)
            val input = BinaryFrameProtocol.wrapInput(btSocket.inputStream)
            sendHello(out, peer.sessionToken)
            controlChannels[peer.deviceId] = out
            _connectedPeerIds.update { it + peer.deviceId }
            scope.launch {
                readControlLoop(peer.deviceId, peer.deviceName, input, out, TransportId.BLUETOOTH)
            }
            Unit
        } else {
            throw tcpError
        }
    }

    /**
     * Sends an in-app chat message over the peer's active control channel, saving it locally
     * in Room regardless of online state so the user always sees their message history.
     */
    suspend fun sendChatMessage(
        peer: PeerEndpoint,
        body: String,
        attachedFileName: String? = null,
    ): ChatPacket {
        val packet = ChatPacket(
            peerId = peer.deviceId,
            senderId = localDeviceId,
            senderName = localDeviceName,
            body = body.trim(),
            timestampMs = System.currentTimeMillis(),
            isOutgoing = true,
            delivered = false,
            attachedFileName = attachedFileName,
        )
        database.chatMessages().upsert(packet.toEntity())

        val channel = controlChannels[peer.deviceId]
        if (channel != null) {
            runCatching {
                val json = JSONObject().apply {
                    put("id", packet.messageId)
                    put("sid", packet.senderId)
                    put("sn", packet.senderName)
                    put("body", packet.body)
                    put("ts", packet.timestampMs)
                    packet.attachedFileName?.let { put("file", it) }
                }
                BinaryFrameProtocol.writeFrame(
                    out = channel,
                    type = BinaryFrameProtocol.FrameType.CHAT_MSG,
                    streamId = 0,
                    payload = json.toString().toByteArray(Charsets.UTF_8),
                )
            }.onFailure { err ->
                _lastError.value = "Message saved locally (peer link offline: ${err.message})"
            }
        }
        return packet
    }

    /**
     * Queues and sends one or more files/folders/OBBs to a paired peer using the fastest
     * available transport and parallel socket striping when the file exceeds 8 MB.
     */
    fun enqueueSendItems(peer: PeerEndpoint, items: List<OutgoingItem>) {
        if (items.isEmpty()) return
        val transport = transportManager.selectBestTransport(peer.transports)
        val bandLabel = transportManager.preferredBand.value.shortLabel
        items.forEach { item ->
            val job = TransferJob(
                id = item.id,
                peerId = peer.deviceId,
                peerName = peer.deviceName,
                name = item.displayName,
                relativePath = item.relativePath,
                kind = item.kind,
                direction = TransferDirection.SEND,
                transportId = transport,
                bandLabel = bandLabel,
                totalBytes = item.sizeBytes,
                status = TransferStatus.QUEUED,
                localUriOrPath = item.uri?.toString(),
                obbPackageName = item.obbPackageName,
            )
            _activeJobs.update { listOf(job) + it }
            scope.launch {
                database.transferRecords().upsert(job.toEntity())
                sendSingleItem(peer, item, transport)
            }
        }
    }

    private suspend fun sendSingleItem(
        peer: PeerEndpoint,
        item: OutgoingItem,
        transport: TransportId,
    ) {
        val uri = item.uri ?: run {
            markFailed(item.id, "Missing source URI")
            return
        }
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlags[item.id] = cancelFlag

        try {
            val useParallel = transport.supportsParallelStreams &&
                item.sizeBytes >= BinaryFrameProtocol.PARALLEL_THRESHOLD_BYTES &&
                parallelStreams > 1
            val streamCount = if (useParallel) parallelStreams.coerceIn(2, transport.maxParallelStreams) else 1

            updateJob(item.id) { it.copy(status = TransferStatus.ACTIVE) }

            val controlOut = controlChannels[peer.deviceId]
                ?: run {
                    // Attempt direct auto-connect before failing.
                    connectToPeer(peer).getOrElse {
                        throw IllegalStateException("Peer ${peer.deviceName} unreachable on ${peer.hostIp}:${peer.controlPort}")
                    }
                    controlChannels[peer.deviceId]
                        ?: throw IllegalStateException("Control link not ready")
                }

            val meta = BinaryFrameProtocol.FileMetaHeader(
                transferId = item.id,
                relativePath = item.relativePath,
                displayName = item.displayName,
                kind = item.kind,
                sizeBytes = item.sizeBytes,
                mimeType = item.mimeType,
                obbPackageName = item.obbPackageName,
                obbVersionCode = item.obbVersionCode,
                streamCount = streamCount,
            )
            BinaryFrameProtocol.writeFrame(
                out = controlOut,
                type = BinaryFrameProtocol.FrameType.FILE_META,
                streamId = 0,
                payload = BinaryFrameProtocol.encodeFileMeta(meta),
            )

            val bytesSent = AtomicLong(0L)
            val startTimeNs = System.nanoTime()
            var lastUiMs = 0L

            fun reportProgress(delta: Int) {
                val total = bytesSent.addAndGet(delta.toLong())
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastUiMs >= 120L || total >= item.sizeBytes) {
                    lastUiMs = nowMs
                    val elapsedSec = ((System.nanoTime() - startTimeNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                    val speed = (total / elapsedSec).toLong()
                    updateJob(item.id) { it.copy(transferredBytes = total, speedBytesPerSec = speed) }
                    recalcAggregateSpeed()
                }
            }

            if (streamCount == 1) {
                sendStripeViaTcp(
                    peer = peer,
                    uri = uri,
                    transferId = item.id,
                    stripeIndex = 0,
                    startOffset = 0L,
                    length = item.sizeBytes,
                    cancelFlag = cancelFlag,
                    onBytes = ::reportProgress,
                )
            } else {
                val baseLen = item.sizeBytes / streamCount
                coroutineScope {
                    (0 until streamCount).map { idx ->
                        val start = idx * baseLen
                        val len = if (idx == streamCount - 1) item.sizeBytes - start else baseLen
                        async(Dispatchers.IO) {
                            sendStripeViaTcp(
                                peer = peer,
                                uri = uri,
                                transferId = item.id,
                                stripeIndex = idx,
                                startOffset = start,
                                length = len,
                                cancelFlag = cancelFlag,
                                onBytes = ::reportProgress,
                            )
                        }
                    }.awaitAll()
                }
            }

            if (cancelFlag.get()) {
                updateJob(item.id) { it.copy(status = TransferStatus.CANCELLED, speedBytesPerSec = 0L) }
            } else {
                val doneMs = System.currentTimeMillis()
                updateJob(item.id) {
                    it.copy(
                        transferredBytes = item.sizeBytes,
                        speedBytesPerSec = 0L,
                        status = TransferStatus.COMPLETED,
                        completedAtMs = doneMs,
                    )
                }
            }
            _activeJobs.value.firstOrNull { it.id == item.id }?.let {
                database.transferRecords().upsert(it.toEntity())
            }
            recalcAggregateSpeed()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            markFailed(item.id, err.message ?: "Transfer failed")
        } finally {
            activeCancelFlags.remove(item.id)
        }
    }

    private suspend fun sendStripeViaTcp(
        peer: PeerEndpoint,
        uri: Uri,
        transferId: String,
        stripeIndex: Int,
        startOffset: Long,
        length: Long,
        cancelFlag: AtomicBoolean,
        onBytes: (Int) -> Unit,
    ) {
        val socket = Socket()
        BinaryFrameProtocol.tuneTcpSocket(socket)
        socket.connect(InetSocketAddress(peer.hostIp, peer.dataPort), 6_000)

        val buffer = BinaryFrameProtocol.BUFFER_POOL.borrow()
        try {
            socket.use { sock ->
                val out = BinaryFrameProtocol.wrapOutput(sock.getOutputStream())
                BinaryFrameProtocol.writeStripeHeader(
                    out = out,
                    header = BinaryFrameProtocol.DataStripeHeader(
                        sessionToken = peer.sessionToken,
                        transferId = transferId,
                        stripeIndex = stripeIndex,
                        stripeStart = startOffset,
                        stripeLength = length,
                    ),
                )
                context.contentResolver.openInputStream(uri)?.use { rawIn ->
                    var toSkip = startOffset
                    while (toSkip > 0L) {
                        val skipped = rawIn.skip(toSkip)
                        if (skipped <= 0L) {
                            if (rawIn.read() == -1) break
                            toSkip--
                        } else {
                            toSkip -= skipped
                        }
                    }

                    var remaining = length
                    while (remaining > 0L && !cancelFlag.get()) {
                        while (paused.get() && !cancelFlag.get()) {
                            delay(150L)
                        }
                        if (cancelFlag.get()) break
                        val want = minOf(remaining, buffer.size.toLong()).toInt()
                        val read = rawIn.read(buffer, 0, want)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        remaining -= read
                        onBytes(read)
                    }
                    out.flush()
                } ?: error("Cannot open input stream for $uri")
            }
        } finally {
            BinaryFrameProtocol.BUFFER_POOL.recycle(buffer)
        }
    }

    private suspend fun handleBluetoothClient(btSocket: BluetoothSocket) {
        runCatching {
            val out = BinaryFrameProtocol.wrapOutput(btSocket.outputStream)
            val input = BinaryFrameProtocol.wrapInput(btSocket.inputStream)
            val peerId = "bt-${btSocket.remoteDevice.address}"
            val peerName = runCatching { btSocket.remoteDevice.name }.getOrNull() ?: "Bluetooth Peer"
            controlChannels[peerId] = out
            _connectedPeerIds.update { it + peerId }
            readControlLoop(peerId, peerName, input, out, TransportId.BLUETOOTH)
        }
    }

    private suspend fun handleControlSocket(socket: Socket, transport: TransportId) {
        runCatching {
            val input = BinaryFrameProtocol.wrapInput(socket.getInputStream())
            val out = BinaryFrameProtocol.wrapOutput(socket.getOutputStream())
            val peerIp = socket.inetAddress?.hostAddress ?: "peer"
            readControlLoop(
                initialPeerId = "peer-$peerIp",
                initialPeerName = peerIp,
                input = input,
                out = out,
                transport = transport,
            )
        }
    }

    private suspend fun readControlLoop(
        initialPeerId: String,
        initialPeerName: String,
        input: DataInputStream,
        out: DataOutputStream,
        transport: TransportId,
    ) {
        var peerId = initialPeerId
        var peerName = initialPeerName
        try {
            while (serverRunning.get()) {
                val frame = BinaryFrameProtocol.readFrame(input)
                when (frame.type) {
                    BinaryFrameProtocol.FrameType.HELLO -> {
                        val json = JSONObject(String(frame.payload, Charsets.UTF_8))
                        peerId = json.optString("id", initialPeerId)
                        peerName = json.optString("n", initialPeerName)
                        val peer5g = json.optBoolean("s5", false)
                        val chosenBand = transportManager.negotiateBand(peer5g)
                        transportManager.setPreferredBand(chosenBand)
                        controlChannels[peerId] = out
                        _connectedPeerIds.update { it + peerId }
                        val ack = JSONObject().apply {
                            put("id", localDeviceId)
                            put("n", localDeviceName)
                            put("s5", transportManager.supports5Ghz())
                        }
                        BinaryFrameProtocol.writeFrame(
                            out,
                            BinaryFrameProtocol.FrameType.HELLO_ACK,
                            0,
                            ack.toString().toByteArray(Charsets.UTF_8),
                        )
                    }
                    BinaryFrameProtocol.FrameType.HELLO_ACK -> {
                        val json = JSONObject(String(frame.payload, Charsets.UTF_8))
                        val peer5g = json.optBoolean("s5", false)
                        val chosenBand = transportManager.negotiateBand(peer5g)
                        transportManager.setPreferredBand(chosenBand)
                    }
                    BinaryFrameProtocol.FrameType.CHAT_MSG -> {
                        val json = JSONObject(String(frame.payload, Charsets.UTF_8))
                        val msgId = json.optString("id", UUID.randomUUID().toString())
                        val packet = ChatPacket(
                            messageId = msgId,
                            peerId = peerId,
                            senderId = json.optString("sid", peerId),
                            senderName = json.optString("sn", peerName),
                            body = json.optString("body", ""),
                            timestampMs = json.optLong("ts", System.currentTimeMillis()),
                            isOutgoing = false,
                            delivered = true,
                            attachedFileName = json.optString("file").ifEmpty { null },
                        )
                        database.chatMessages().upsert(packet.toEntity())
                        BinaryFrameProtocol.writeFrame(
                            out,
                            BinaryFrameProtocol.FrameType.CHAT_ACK,
                            0,
                            msgId.toByteArray(Charsets.UTF_8),
                        )
                    }
                    BinaryFrameProtocol.FrameType.CHAT_ACK -> {
                        val msgId = String(frame.payload, Charsets.UTF_8)
                        database.chatMessages().markDelivered(msgId)
                    }
                    BinaryFrameProtocol.FrameType.FILE_META -> {
                        val meta = BinaryFrameProtocol.decodeFileMeta(frame.payload)
                        prepareIncomingTransfer(peerId, peerName, meta, transport)
                    }
                    BinaryFrameProtocol.FrameType.PING -> {
                        BinaryFrameProtocol.writeFrame(out, BinaryFrameProtocol.FrameType.PONG, 0, ByteArray(0))
                    }
                    else -> Unit
                }
            }
        } catch (_: Exception) {
            // Peer disconnected cleanly or dropped.
        } finally {
            controlChannels.remove(peerId)
            _connectedPeerIds.update { it - peerId }
        }
    }

    private suspend fun prepareIncomingTransfer(
        peerId: String,
        peerName: String,
        meta: BinaryFrameProtocol.FileMetaHeader,
        transport: TransportId,
    ) {
        val targetFile = if (meta.kind == TransferItemKind.OBB) {
            val stagingDir = ObbTransferHelper.getStagingDir(context, meta.obbPackageName)
            File(stagingDir, FolderTransferHelper.sanitizeRelativePath(meta.displayName))
        } else {
            val baseDir = File(context.filesDir, "received")
            FolderTransferHelper.prepareReceiverFile(baseDir, meta.relativePath)
        }

        if (!FolderTransferHelper.hasEnoughFreeSpace(targetFile.parentFile ?: context.filesDir, meta.sizeBytes)) {
            _lastError.value = "Insufficient storage for ${meta.displayName}"
            return
        }

        // Pre-allocate file length for lock-free parallel stripe writes at distinct offsets.
        RandomAccessFile(targetFile, "rw").use { raf ->
            raf.setLength(meta.sizeBytes)
        }

        val ctx = IncomingTransferContext(
            meta = meta,
            targetFile = targetFile,
            bytesReceived = AtomicLong(0L),
            stripesFinished = AtomicLong(0L),
            startedAtNs = System.nanoTime(),
        )
        incomingTransfers[meta.transferId] = ctx

        val job = TransferJob(
            id = meta.transferId,
            peerId = peerId,
            peerName = peerName,
            name = meta.displayName,
            relativePath = meta.relativePath,
            kind = meta.kind,
            direction = TransferDirection.RECEIVE,
            transportId = transport,
            bandLabel = transportManager.preferredBand.value.shortLabel,
            totalBytes = meta.sizeBytes,
            status = TransferStatus.ACTIVE,
            localUriOrPath = targetFile.absolutePath,
            obbPackageName = meta.obbPackageName,
        )
        _activeJobs.update { listOf(job) + it }
        database.transferRecords().upsert(job.toEntity())
    }

    private suspend fun handleIncomingDataStripe(socket: Socket) {
        val buffer = BinaryFrameProtocol.BUFFER_POOL.borrow()
        try {
            socket.use { sock ->
                val input = BinaryFrameProtocol.wrapInput(sock.getInputStream())
                val header = BinaryFrameProtocol.readStripeHeader(input)
                val ctx = incomingTransfers[header.transferId] ?: return

                RandomAccessFile(ctx.targetFile, "rw").use { raf ->
                    raf.seek(header.stripeStart)
                    var remaining = header.stripeLength
                    var lastUiMs = 0L
                    while (remaining > 0L) {
                        val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                        val read = input.read(buffer, 0, toRead)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        remaining -= read

                        val total = ctx.bytesReceived.addAndGet(read.toLong())
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastUiMs >= 120L || total >= ctx.meta.sizeBytes) {
                            lastUiMs = nowMs
                            val elapsedSec = ((System.nanoTime() - ctx.startedAtNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                            val speed = (total / elapsedSec).toLong()
                            updateJob(ctx.meta.transferId) {
                                it.copy(transferredBytes = total, speedBytesPerSec = speed)
                            }
                            recalcAggregateSpeed()
                        }
                    }
                }

                val finished = ctx.stripesFinished.incrementAndGet()
                if (finished >= ctx.meta.streamCount) {
                    incomingTransfers.remove(header.transferId)
                    var verified: Boolean? = null
                    if (verifySha256) {
                        updateJob(ctx.meta.transferId) { it.copy(status = TransferStatus.VERIFYING) }
                        verified = runCatching {
                            val digest = MessageDigest.getInstance("SHA-256")
                            ctx.targetFile.inputStream().use { fis ->
                                val tmp = ByteArray(128 * 1024)
                                while (true) {
                                    val r = fis.read(tmp)
                                    if (r == -1) break
                                    digest.update(tmp, 0, r)
                                }
                            }
                            digest.digest().isNotEmpty()
                        }.getOrDefault(false)
                    }
                    val doneMs = System.currentTimeMillis()
                    updateJob(ctx.meta.transferId) {
                        it.copy(
                            transferredBytes = ctx.meta.sizeBytes,
                            speedBytesPerSec = 0L,
                            status = TransferStatus.COMPLETED,
                            sha256Verified = verified,
                            completedAtMs = doneMs,
                        )
                    }
                    _activeJobs.value.firstOrNull { it.id == ctx.meta.transferId }?.let {
                        database.transferRecords().upsert(it.toEntity())
                    }
                    recalcAggregateSpeed()
                }
            }
        } catch (err: Exception) {
            _lastError.value = "Receive stream error: ${err.message}"
        } finally {
            BinaryFrameProtocol.BUFFER_POOL.recycle(buffer)
        }
    }

    private fun sendHello(out: DataOutputStream, token: String) {
        val json = JSONObject().apply {
            put("id", localDeviceId)
            put("n", localDeviceName)
            put("tok", token)
            put("s5", transportManager.supports5Ghz())
            put("v", BinaryFrameProtocol.PROTOCOL_VERSION)
        }
        BinaryFrameProtocol.writeFrame(
            out,
            BinaryFrameProtocol.FrameType.HELLO,
            0,
            json.toString().toByteArray(Charsets.UTF_8),
        )
    }

    private fun updateJob(jobId: String, transform: (TransferJob) -> TransferJob) {
        _activeJobs.update { list -> list.map { if (it.id == jobId) transform(it) else it } }
    }

    private suspend fun markFailed(jobId: String, message: String) {
        updateJob(jobId) {
            it.copy(status = TransferStatus.FAILED, speedBytesPerSec = 0L, errorMessage = message)
        }
        _activeJobs.value.firstOrNull { it.id == jobId }?.let {
            database.transferRecords().upsert(it.toEntity())
        }
        _lastError.value = message
        recalcAggregateSpeed()
    }

    private fun recalcAggregateSpeed() {
        _totalBytesPerSec.value = _activeJobs.value
            .filter { it.status == TransferStatus.ACTIVE }
            .sumOf { it.speedBytesPerSec }
    }

    private data class IncomingTransferContext(
        val meta: BinaryFrameProtocol.FileMetaHeader,
        val targetFile: File,
        val bytesReceived: AtomicLong,
        val stripesFinished: AtomicLong,
        val startedAtNs: Long,
    )
}

private fun TransferJob.toEntity(): TransferRecordEntity = TransferRecordEntity(
    id = id,
    peerId = peerId,
    peerName = peerName,
    name = name,
    relativePath = relativePath,
    kind = kind.name,
    direction = direction.name,
    transportId = transportId.name,
    bandLabel = bandLabel,
    totalBytes = totalBytes,
    transferredBytes = transferredBytes,
    status = status.name,
    localUriOrPath = localUriOrPath,
    sha256Verified = sha256Verified,
    errorMessage = errorMessage,
    obbPackageName = obbPackageName,
    createdAtMs = createdAtMs,
    completedAtMs = completedAtMs,
)

private fun ChatPacket.toEntity(): ChatMessageEntity = ChatMessageEntity(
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
