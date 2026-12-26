package com.example.transfer.model

import android.net.Uri
import java.util.UUID

enum class TransportId(
    val displayName: String,
    val shortName: String,
    val basePriority: Int,
    val supportsParallelStreams: Boolean,
    val maxParallelStreams: Int,
    val typicalThroughputLabel: String,
) {
    WIFI_DIRECT("Wi-Fi Direct", "P2P", 100, true, 4, "Up to 800 Mbps"),
    WIFI_HOTSPOT("Wi-Fi Hotspot", "AP", 90, true, 4, "Up to 600 Mbps"),
    USB("USB Link", "USB", 95, true, 4, "Up to 480 Mbps–5 Gbps"),
    BLUETOOTH("Bluetooth RFCOMM", "BT", 20, false, 1, "Up to 2 Mbps"),
}

enum class WifiBand(val displayName: String, val shortLabel: String, val frequencyMhzHint: Int?) {
    AUTO_DUAL("Auto Dual (5 + 2.4 GHz)", "5 + 2.4", null),
    BAND_5_GHZ("5 GHz Preferred", "5 GHz", 5180),
    BAND_2_4_GHZ("2.4 GHz Only", "2.4 GHz", 2437),
}

enum class TransferItemKind(val wireCode: Byte, val label: String) {
    FILE(0, "File"),
    FOLDER_FILE(1, "Folder"),
    OBB(2, "OBB"),
    APK(3, "APK");

    companion object {
        fun fromCode(code: Byte): TransferItemKind =
            entries.firstOrNull { it.wireCode == code } ?: FILE
    }
}

enum class TransferDirection { SEND, RECEIVE }

enum class TransferStatus {
    QUEUED,
    ACTIVE,
    PAUSED,
    VERIFYING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class OutgoingItem(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri? = null,
    val displayName: String,
    val relativePath: String, // e.g. "Photos/Trip/img1.jpg" or "main.12.com.game/main.12.com.game.obb"
    val sizeBytes: Long,
    val mimeType: String = "application/octet-stream",
    val kind: TransferItemKind = TransferItemKind.FILE,
    val obbPackageName: String? = null,
    val obbVersionCode: Int? = null,
    val sha256Hex: String? = null,
)

data class TransferJob(
    val id: String,
    val peerId: String,
    val peerName: String,
    val name: String,
    val relativePath: String,
    val kind: TransferItemKind,
    val direction: TransferDirection,
    val transportId: TransportId,
    val bandLabel: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: TransferStatus = TransferStatus.QUEUED,
    val localUriOrPath: String? = null,
    val sha256Verified: Boolean? = null,
    val errorMessage: String? = null,
    val obbPackageName: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null,
) {
    val progressFraction: Float
        get() = if (totalBytes <= 0L) {
            if (status == TransferStatus.COMPLETED) 1f else 0f
        } else {
            (transferredBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0).toFloat()
        }

    val etaSeconds: Long?
        get() {
            if (status != TransferStatus.ACTIVE || speedBytesPerSec <= 0L) return null
            val remaining = (totalBytes - transferredBytes).coerceAtLeast(0L)
            return remaining / speedBytesPerSec
        }
}

data class PairingPayload(
    val version: Int = 1,
    val deviceId: String,
    val deviceName: String,
    val hostIp: String,
    val controlPort: Int,
    val dataPort: Int,
    val sessionToken: String,
    val transports: List<TransportId>,
    val preferredBand: WifiBand,
    val hotspotSsid: String? = null,
    val hotspotPassword: String? = null,
    val bluetoothAddress: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class PeerEndpoint(
    val deviceId: String,
    val deviceName: String,
    val hostIp: String,
    val controlPort: Int,
    val dataPort: Int,
    val sessionToken: String,
    val transports: List<TransportId>,
    val activeBand: WifiBand = WifiBand.AUTO_DUAL,
    val bluetoothAddress: String? = null,
    val connected: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis(),
)

data class ChatPacket(
    val messageId: String = UUID.randomUUID().toString(),
    val peerId: String,
    val senderId: String,
    val senderName: String,
    val body: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isOutgoing: Boolean,
    val delivered: Boolean = false,
    val attachedFileName: String? = null,
)

sealed interface TransportState {
    data object Disabled : TransportState
    data object Unavailable : TransportState
    data class PermissionRequired(val permissions: List<String>) : TransportState
    data object Starting : TransportState
    data class Ready(val detail: String, val endpointAddress: String? = null, val bandMhz: Int? = null) : TransportState
    data class Connected(val peerLabel: String, val linkSpeedMbps: Int? = null, val bandMhz: Int? = null) : TransportState
    data class Error(val message: String) : TransportState
}

data class TransportSnapshot(
    val id: TransportId,
    val enabled: Boolean,
    val available: Boolean,
    val state: TransportState,
    val activeBandLabel: String,
    val osNote: String,
    val minApiNote: String,
    val supportsConcurrent: Boolean = true,
)

data class CompatibilityEntry(
    val apiRange: String,
    val feature: String,
    val behavior: String,
    val supportedOnThisDevice: Boolean,
    val limitation: String? = null,
)

data class DeviceCapabilitiesSnapshot(
    val sdkInt: Int,
    val releaseName: String,
    val deviceModel: String,
    val hasWifiDirect: Boolean,
    val supports5Ghz: Boolean,
    val supportsLocalOnlyHotspot: Boolean,
    val hasBluetooth: Boolean,
    val bluetoothEnabled: Boolean,
    val hasUsbHost: Boolean,
    val hasUsbAccessory: Boolean,
    val usbNetworkInterfaces: List<String>,
    val localIpv4Addresses: List<String>,
    val isPowerSaveMode: Boolean,
    val isIgnoringBatteryOptimizations: Boolean,
    val isDeviceIdleMode: Boolean,
    val missingPermissions: List<String>,
    val compatibilityMatrix: List<CompatibilityEntry>,
)
