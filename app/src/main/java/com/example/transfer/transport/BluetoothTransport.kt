package com.example.transfer.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.TransportState
import com.example.transfer.model.WifiBand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Classic Bluetooth RFCOMM transport for control/chat fallback and small file sharing.
 *
 * Throughput note: Classic Bluetooth caps around ~1.5–2 Mbps and supports a single stream;
 * Share Box automatically ranks Wi-Fi Direct, USB, and Hotspot higher for large files/OBBs.
 */
class BluetoothTransport(private val context: Context) : ShareTransport {

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("8f13d8c4-5b6a-4f3b-9e6a-0c7a5f9b4d21")
        const val SERVICE_NAME = "ShareBoxRFCOMM"
    }

    override val id: TransportId = TransportId.BLUETOOTH

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var acceptJob: Job? = null
    private var serverSocket: BluetoothServerSocket? = null
    private var isEnabled = false

    private var onIncomingSocket: ((BluetoothSocket) -> Unit)? = null

    private val _snapshot = MutableStateFlow(
        TransportSnapshot(
            id = id,
            enabled = false,
            available = isHardwareAvailable(),
            state = if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable,
            activeBandLabel = "2.4 GHz RFCOMM",
            osNote = osVersionNote(),
            minApiNote = "API 21+ (new perms API 31+)",
        ),
    )
    override val snapshot: StateFlow<TransportSnapshot> = _snapshot.asStateFlow()

    fun setIncomingSocketHandler(handler: (BluetoothSocket) -> Unit) {
        onIncomingSocket = handler
    }

    override fun isHardwareAvailable(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) && adapter != null

    override fun requiredPermissions(): List<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> listOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
        )
        else -> emptyList()
    }

    override fun hasRequiredPermissions(): Boolean = requiredPermissions().all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun localAddressIfPermitted(): String? {
        if (!hasRequiredPermissions()) return null
        return runCatching {
            val addr = adapter?.address
            // Android 6+ returns placeholder "02:00:00:00:00:00" to third-party apps.
            if (addr == "02:00:00:00:00:00") null else addr
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    override suspend fun start(preferredBand: WifiBand) {
        isEnabled = true
        if (!isHardwareAvailable()) {
            updateState(TransportState.Unavailable)
            return
        }
        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            updateState(TransportState.PermissionRequired(missing))
            return
        }
        val btAdapter = adapter ?: return
        if (!btAdapter.isEnabled) {
            updateState(TransportState.Error("Enable Bluetooth in system settings"))
            return
        }

        updateState(TransportState.Starting)
        acceptJob?.cancel()
        acceptJob = scope.launch {
            runCatching {
                serverSocket = btAdapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                updateState(TransportState.Ready("RFCOMM server listening (1 stream, ideal for chat/small files)"))
                while (isActive) {
                    val client = serverSocket?.accept() ?: break
                    onIncomingSocket?.invoke(client)
                }
            }.onFailure { err ->
                if (isEnabled && isActive) {
                    updateState(TransportState.Error("BT listener stopped: ${err.message}"))
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun openClientSocket(remoteAddress: String): Result<BluetoothSocket> = runCatching {
        require(hasRequiredPermissions()) { "Missing Bluetooth permissions" }
        val device = adapter?.getRemoteDevice(remoteAddress)
            ?: error("Bluetooth adapter unavailable")
        val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
        adapter?.cancelDiscovery()
        socket.connect()
        socket
    }

    override suspend fun stop() {
        isEnabled = false
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        updateState(if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable)
    }

    override suspend fun applyBandPreference(preferredBand: WifiBand) {
        // Bluetooth Classic operates exclusively in 2.4 GHz ISM band.
    }

    override fun refreshState() {
        if (!isEnabled) {
            updateState(if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable)
        } else if (!hasRequiredPermissions()) {
            updateState(TransportState.PermissionRequired(requiredPermissions()))
        }
    }

    private fun osVersionNote(): String = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            "Uses BLUETOOTH_CONNECT / SCAN / ADVERTISE runtime permissions."
        else ->
            "Uses install-time legacy BLUETOOTH permissions (API ≤30)."
    }

    private fun updateState(newState: TransportState) {
        _snapshot.value = _snapshot.value.copy(
            enabled = isEnabled,
            available = isHardwareAvailable(),
            state = newState,
            osNote = osVersionNote(),
        )
    }
}
