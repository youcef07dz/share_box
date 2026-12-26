package com.example.transfer.transport

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.NetworkInfo
import android.net.wifi.WifiManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.TransportState
import com.example.transfer.model.WifiBand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Wi-Fi Direct (P2P) transport backed by [WifiP2pManager].
 *
 * Band handling:
 *  - API 29+ (Android 10+): Uses [WifiP2pConfig.Builder.setGroupOperatingBand] to prefer
 *    5 GHz (`GROUP_OWNER_BAND_5GHZ`) or 2.4 GHz (`GROUP_OWNER_BAND_2GHZ`).
 *  - API 21–28: OS controls the operating channel; frequency cannot be forced via public API.
 *
 * Permissions:
 *  - API 33+: `NEARBY_WIFI_DEVICES` (`neverForLocation`).
 *  - API 23–32: `ACCESS_FINE_LOCATION`.
 */
class WifiDirectTransport(private val context: Context) : ShareTransport {

    override val id: TransportId = TransportId.WIFI_DIRECT

    private val wifiP2pManager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var channel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false
    private var activeBand: WifiBand = WifiBand.AUTO_DUAL
    private var isEnabled = false

    val discoveredPeers = MutableStateFlow<List<WifiP2pDevice>>(emptyList())
    val groupOwnerAddress = MutableStateFlow<String?>(null)

    private val _snapshot = MutableStateFlow(
        TransportSnapshot(
            id = id,
            enabled = false,
            available = isHardwareAvailable(),
            state = if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable,
            activeBandLabel = resolveBandLabel(WifiBand.AUTO_DUAL),
            osNote = osVersionNote(),
            minApiNote = "API 14+ (5 GHz band hint API 29+)",
        ),
    )
    override val snapshot: StateFlow<TransportSnapshot> = _snapshot.asStateFlow()

    private val p2pReceiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (state != WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        updateState(TransportState.Error("Turn on Wi-Fi to enable Wi-Fi Direct"))
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeersInternal()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val netInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO, NetworkInfo::class.java)
                    } else {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO)
                    }
                    if (netInfo?.isConnected == true) {
                        requestConnectionInfoInternal()
                    } else if (isEnabled) {
                        groupOwnerAddress.value = null
                        updateState(TransportState.Ready("Listening for nearby P2P peers"))
                    }
                }
            }
        }
    }

    override fun isHardwareAvailable(): Boolean =
        wifiP2pManager != null &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    override fun requiredPermissions(): List<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ->
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        else -> emptyList()
    }

    override fun hasRequiredPermissions(): Boolean = requiredPermissions().all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    override suspend fun start(preferredBand: WifiBand) {
        activeBand = preferredBand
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

        updateState(TransportState.Starting)
        val manager = wifiP2pManager ?: return
        if (channel == null) {
            channel = manager.initialize(context, context.mainLooper) {
                updateState(TransportState.Error("Wi-Fi Direct channel disconnected"))
            }
        }
        registerReceiverIfNeeded()
        val ch = channel ?: return

        manager.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                updateState(
                    TransportState.Ready(
                        detail = "Discoverable (${resolveBandLabel(activeBand)})",
                        bandMhz = preferredBand.frequencyMhzHint,
                    ),
                )
            }

            override fun onFailure(reason: Int) {
                updateState(TransportState.Error("P2P discovery failed (${p2pReasonLabel(reason)})"))
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun createGroupWithPreferredBand() {
        val manager = wifiP2pManager ?: return
        val ch = channel ?: return
        if (!hasRequiredPermissions()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val builder = WifiP2pConfig.Builder()
                .setNetworkName("DIRECT-SB-ShareBox")
                .setPassphrase("ShareBox2026")
            when (activeBand) {
                WifiBand.BAND_5_GHZ, WifiBand.AUTO_DUAL -> {
                    if (supports5Ghz()) {
                        builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                    } else {
                        builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
                    }
                }
                WifiBand.BAND_2_4_GHZ -> {
                    builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
                }
            }
            runCatching {
                manager.createGroup(ch, builder.build(), object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        updateState(
                            TransportState.Ready(
                                detail = "P2P Group Owner active (${resolveBandLabel(activeBand)})",
                                bandMhz = if (supports5Ghz() && activeBand != WifiBand.BAND_2_4_GHZ) 5180 else 2437,
                            ),
                        )
                    }

                    override fun onFailure(reason: Int) {
                        updateState(TransportState.Error("Group create failed (${p2pReasonLabel(reason)})"))
                    }
                })
            }.onFailure {
                updateState(TransportState.Error("P2P group config unsupported: ${it.message}"))
            }
        } else {
            manager.createGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    updateState(TransportState.Ready("P2P Group Owner active (OS band)"))
                }

                override fun onFailure(reason: Int) {
                    updateState(TransportState.Error("Group create failed (${p2pReasonLabel(reason)})"))
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(deviceAddress: String) {
        val manager = wifiP2pManager ?: return
        val ch = channel ?: return
        if (!hasRequiredPermissions()) return
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
        }
        manager.connect(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                updateState(TransportState.Starting)
            }

            override fun onFailure(reason: Int) {
                updateState(TransportState.Error("P2P connect failed (${p2pReasonLabel(reason)})"))
            }
        })
    }

    override suspend fun stop() {
        isEnabled = false
        unregisterReceiverIfNeeded()
        val manager = wifiP2pManager
        val ch = channel
        if (manager != null && ch != null && hasRequiredPermissions()) {
            runCatching { manager.stopPeerDiscovery(ch, null) }
            runCatching { manager.removeGroup(ch, null) }
        }
        discoveredPeers.value = emptyList()
        groupOwnerAddress.value = null
        updateState(if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable)
    }

    override suspend fun applyBandPreference(preferredBand: WifiBand) {
        activeBand = preferredBand
        _snapshot.value = _snapshot.value.copy(
            activeBandLabel = resolveBandLabel(preferredBand),
        )
    }

    override fun refreshState() {
        if (!isEnabled) {
            updateState(if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable)
            return
        }
        if (!hasRequiredPermissions()) {
            updateState(TransportState.PermissionRequired(requiredPermissions()))
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestPeersInternal() {
        val manager = wifiP2pManager ?: return
        val ch = channel ?: return
        if (!hasRequiredPermissions()) return
        manager.requestPeers(ch) { peers ->
            discoveredPeers.value = peers.deviceList.toList()
        }
    }

    private fun requestConnectionInfoInternal() {
        val manager = wifiP2pManager ?: return
        val ch = channel ?: return
        manager.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
            val goIp = info?.groupOwnerAddress?.hostAddress
            if (info?.groupFormed == true && !goIp.isNullOrBlank()) {
                groupOwnerAddress.value = goIp
                val band = if (supports5Ghz() && activeBand != WifiBand.BAND_2_4_GHZ) 5180 else 2437
                updateState(
                    TransportState.Connected(
                        peerLabel = if (info.isGroupOwner) "Group Owner ($goIp)" else "Peer ($goIp)",
                        linkSpeedMbps = if (band >= 5000) 866 else 144,
                        bandMhz = band,
                    ),
                )
            }
        }
    }

    private fun registerReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, p2pReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterReceiverIfNeeded() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(p2pReceiver) }
        receiverRegistered = false
    }

    private fun supports5Ghz(): Boolean =
        wifiManager?.is5GHzBandSupported == true

    private fun resolveBandLabel(band: WifiBand): String = when {
        band == WifiBand.BAND_5_GHZ && !supports5Ghz() -> "2.4 GHz (5 GHz N/A)"
        band == WifiBand.AUTO_DUAL && supports5Ghz() -> "5 GHz preferred / 2.4 fallback"
        band == WifiBand.AUTO_DUAL -> "2.4 GHz only"
        else -> band.shortLabel
    }

    private fun osVersionNote(): String = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            "Uses NEARBY_WIFI_DEVICES (no location needed) & 5 GHz P2P hint."
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
            "Supports explicit 5 GHz/2.4 GHz group band hint via WifiP2pConfig.Builder."
        else ->
            "OS selects P2P channel automatically; 5 GHz hint unavailable pre-API 29."
    }

    private fun updateState(newState: TransportState) {
        _snapshot.value = _snapshot.value.copy(
            enabled = isEnabled,
            available = isHardwareAvailable(),
            state = newState,
            activeBandLabel = resolveBandLabel(activeBand),
            osNote = osVersionNote(),
        )
    }

    private fun p2pReasonLabel(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "unsupported"
        WifiP2pManager.ERROR -> "internal error"
        WifiP2pManager.BUSY -> "busy"
        else -> "code $reason"
    }
}
