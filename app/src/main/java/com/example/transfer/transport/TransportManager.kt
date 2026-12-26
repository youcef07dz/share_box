package com.example.transfer.transport

import android.content.Context
import android.net.wifi.WifiManager
import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.TransportState
import com.example.transfer.model.WifiBand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Orchestrates all four independent transports concurrently.
 *
 * Route selection policy:
 *  - Ranks available transports dynamically by expected real throughput and active band:
 *      1. Wi-Fi Direct on 5 GHz (`score = 130`)
 *      2. USB RNDIS / Ethernet (`score = 120`)
 *      3. Wi-Fi Hotspot on 5 GHz (`score = 115`)
 *      4. Wi-Fi Direct on 2.4 GHz (`score = 80`)
 *      5. Wi-Fi Hotspot on 2.4 GHz (`score = 75`)
 *      6. Bluetooth RFCOMM (`score = 20`, fallback chat & small files)
 */
class TransportManager(context: Context) {

    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val wifiDirect = WifiDirectTransport(appContext)
    val wifiHotspot = WifiHotspotTransport(appContext)
    val bluetooth = BluetoothTransport(appContext)
    val usb = UsbTransport(appContext)

    private val allTransports: List<ShareTransport> = listOf(wifiDirect, wifiHotspot, usb, bluetooth)

    private val _preferredBand = MutableStateFlow(WifiBand.AUTO_DUAL)
    val preferredBand: StateFlow<WifiBand> = _preferredBand

    val snapshots: StateFlow<List<TransportSnapshot>> = combine(
        wifiDirect.snapshot,
        wifiHotspot.snapshot,
        usb.snapshot,
        bluetooth.snapshot,
    ) { wfd, ap, usbSnap, bt ->
        listOf(wfd, ap, usbSnap, bt)
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = allTransports.map { it.snapshot.value },
    )

    fun transportById(id: TransportId): ShareTransport = when (id) {
        TransportId.WIFI_DIRECT -> wifiDirect
        TransportId.WIFI_HOTSPOT -> wifiHotspot
        TransportId.USB -> usb
        TransportId.BLUETOOTH -> bluetooth
    }

    suspend fun setTransportEnabled(id: TransportId, enabled: Boolean) {
        val transport = transportById(id)
        if (enabled) {
            transport.start(_preferredBand.value)
        } else {
            transport.stop()
        }
    }

    suspend fun setPreferredBand(band: WifiBand) {
        _preferredBand.value = band
        allTransports.forEach { it.applyBandPreference(band) }
    }

    suspend fun stopAll() {
        allTransports.forEach { it.stop() }
    }

    fun refreshAll() {
        allTransports.forEach { it.refreshState() }
    }

    fun activeTransportIds(): List<TransportId> =
        snapshots.value.filter { it.enabled }.map { it.id }

    fun hasAnyActiveTransport(): Boolean =
        snapshots.value.any { it.enabled }

    fun selectBestTransport(preferred: List<TransportId> = activeTransportIds()): TransportId {
        if (preferred.isEmpty()) return TransportId.WIFI_DIRECT
        val bandBonus5Ghz = if (supports5Ghz() && _preferredBand.value != WifiBand.BAND_2_4_GHZ) 30 else 0
        return preferred.maxByOrNull { id ->
            val snap = snapshots.value.firstOrNull { it.id == id }
            val connectedBonus = if (snap?.state is TransportState.Connected) 25 else 0
            val bandBonus = when (id) {
                TransportId.WIFI_DIRECT, TransportId.WIFI_HOTSPOT -> bandBonus5Ghz
                TransportId.USB -> 25
                TransportId.BLUETOOTH -> 0
            }
            id.basePriority + connectedBonus + bandBonus
        } ?: TransportId.WIFI_DIRECT
    }

    fun supports5Ghz(): Boolean = wifiManager?.is5GHzBandSupported == true

    /**
     * Automatically selects 5 GHz only when BOTH this device and the receiver support it;
     * otherwise falls back cleanly to 2.4 GHz.
     */
    fun negotiateBand(peerSupports5Ghz: Boolean): WifiBand {
        return if (supports5Ghz() && peerSupports5Ghz) {
            WifiBand.BAND_5_GHZ
        } else {
            WifiBand.BAND_2_4_GHZ
        }
    }

    fun isWifiEnabled(): Boolean = wifiManager?.isWifiEnabled == true

    /**
     * Turns Wi-Fi on directly on Android 9 and below, or opens Android's official Wi-Fi Panel
     * on Android 10+ (where Google prohibits background apps from toggling Wi-Fi directly).
     */
    @Suppress("DEPRECATION")
    fun ensureWifiEnabled(context: android.content.Context): Boolean {
        val wm = wifiManager ?: return false
        if (wm.isWifiEnabled) return true
        return if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            runCatching { wm.isWifiEnabled = true }.isSuccess && wm.isWifiEnabled
        } else {
            runCatching {
                val panelIntent = android.content.Intent(android.provider.Settings.Panel.ACTION_WIFI).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(panelIntent)
            }
            false
        }
    }

    /**
     * Returns all non-loopback IPv4 addresses on the device, preferring USB/P2P/Wi-Fi interfaces.
     */
    fun getLocalIpv4Addresses(): List<Pair<String, String>> {
        val addresses = mutableListOf<Pair<String, String>>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { ip ->
                            addresses.add(iface.name to ip)
                        }
                    }
                }
            }
        }
        return addresses.sortedByDescending { (name, _) ->
            when {
                name.startsWith("p2p") -> 4
                name.startsWith("rndis") || name.startsWith("usb") -> 3
                name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") -> 2
                else -> 1
            }
        }
    }

    fun primaryHostIp(): String =
        wifiDirect.groupOwnerAddress.value
            ?: getLocalIpv4Addresses().firstOrNull()?.second
            ?: "0.0.0.0"

    fun requiredPermissionsFor(ids: Collection<TransportId>): List<String> =
        ids.flatMap { transportById(it).requiredPermissions() }.distinct()
}
