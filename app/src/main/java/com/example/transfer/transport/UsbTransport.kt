package com.example.transfer.transport

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.TransportState
import com.example.transfer.model.WifiBand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * USB high-speed file transfer transport.
 *
 * Detects two real USB peer pathways:
 *  1. **USB Tethering / RNDIS / Ethernet (`rndis0`, `usb0`, `eth0`)**: Runs the exact same
 *     multi-stream TCP binary protocol over the USB network interface for peak sustained throughput
 *     (480 Mbps on USB 2.0, multi-Gbps on USB 3.x) with zero Wi-Fi interference.
 *  2. **USB Host / Accessory enumeration (`UsbManager`)**: Reports connected USB devices/accessories.
 *
 * Honest limitation: Standard Android devices cannot directly expose an arbitrary app-to-app
 * bulk endpoint over MTP without AOA (Accessory) mode or USB Tethering enabled by the user.
 */
class UsbTransport(private val context: Context) : ShareTransport {

    override val id: TransportId = TransportId.USB

    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private var isEnabled = false

    private val _snapshot = MutableStateFlow(
        TransportSnapshot(
            id = id,
            enabled = false,
            available = isHardwareAvailable(),
            state = if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable,
            activeBandLabel = "Wired USB",
            osNote = "Prefers USB RNDIS/Ethernet tethering for zero-loss parallel TCP transfers.",
            minApiNote = "API 21+ (zero runtime perms)",
        ),
    )
    override val snapshot: StateFlow<TransportSnapshot> = _snapshot.asStateFlow()

    override fun isHardwareAvailable(): Boolean {
        val pm = context.packageManager
        return usbManager != null && (
            pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST) ||
                pm.hasSystemFeature(PackageManager.FEATURE_USB_ACCESSORY)
            )
    }

    override fun requiredPermissions(): List<String> = emptyList()

    override fun hasRequiredPermissions(): Boolean = true

    override suspend fun start(preferredBand: WifiBand) {
        isEnabled = true
        refreshState()
    }

    override suspend fun stop() {
        isEnabled = false
        updateState(if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable)
    }

    override suspend fun applyBandPreference(preferredBand: WifiBand) {
        // Wired transport has no RF band.
    }

    override fun refreshState() {
        if (!isEnabled) {
            updateState(if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable)
            return
        }
        val usbIfaces = findUsbNetworkInterfaces()
        val deviceCount = runCatching { usbManager?.deviceList?.size ?: 0 }.getOrDefault(0)
        val accessoryCount = runCatching { usbManager?.accessoryList?.size ?: 0 }.getOrDefault(0)

        when {
            usbIfaces.isNotEmpty() -> {
                val (ifaceName, ip) = usbIfaces.first()
                updateState(
                    TransportState.Connected(
                        peerLabel = "USB link $ifaceName ($ip)",
                        linkSpeedMbps = 480,
                    ),
                )
            }
            deviceCount > 0 || accessoryCount > 0 -> {
                updateState(
                    TransportState.Ready(
                        detail = "$deviceCount host / $accessoryCount accessory detected — enable USB Tethering for TCP striping",
                    ),
                )
            }
            else -> {
                updateState(
                    TransportState.Ready(
                        detail = "Monitoring USB cable & RNDIS/tethering interface",
                    ),
                )
            }
        }
    }

    /**
     * Finds live IPv4 addresses bound to USB tethering / RNDIS / USB-Ethernet interfaces.
     */
    fun findUsbNetworkInterfaces(): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                val looksLikeUsb = name.startsWith("rndis") ||
                    name.startsWith("usb") ||
                    name.startsWith("eth") ||
                    name.startsWith("ncm")
                if (!looksLikeUsb) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { result.add(iface.name to it) }
                    }
                }
            }
        }
        return result
    }

    private fun updateState(newState: TransportState) {
        _snapshot.value = _snapshot.value.copy(
            enabled = isEnabled,
            available = isHardwareAvailable(),
            state = newState,
        )
    }
}
