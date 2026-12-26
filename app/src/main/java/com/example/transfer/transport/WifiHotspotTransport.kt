package com.example.transfer.transport

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.transfer.model.TransportId
import com.example.transfer.model.TransportSnapshot
import com.example.transfer.model.TransportState
import com.example.transfer.model.WifiBand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local-only Wi-Fi Hotspot transport backed by [WifiManager.startLocalOnlyHotspot] (API 26+).
 *
 * Honest Android version constraints:
 *  - API 26+ (Android 8.0+): Official public API creates an isolated peer-to-peer hotspot
 *    (no internet routing) with OS-generated SSID & passphrase suitable for QR pairing.
 *  - API 21–25: No public hotspot creation API exists; falls back to instructing the user to
 *    enable the system Portable Hotspot manually.
 *  - Band selection: Public SDK cannot force 5 GHz on LocalOnlyHotspot directly (`SoftApConfiguration`
 *    is system-only on standard builds); device OS picks 5 GHz when supported & idle.
 */
class WifiHotspotTransport(private val context: Context) : ShareTransport {

    override val id: TransportId = TransportId.WIFI_HOTSPOT

    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var activeBand: WifiBand = WifiBand.AUTO_DUAL
    private var isEnabled = false

    val activeSsid = MutableStateFlow<String?>(null)
    val activePassphrase = MutableStateFlow<String?>(null)

    private val _snapshot = MutableStateFlow(
        TransportSnapshot(
            id = id,
            enabled = false,
            available = isHardwareAvailable(),
            state = if (isHardwareAvailable()) TransportState.Disabled else TransportState.Unavailable,
            activeBandLabel = resolveBandLabel(WifiBand.AUTO_DUAL),
            osNote = osVersionNote(),
            minApiNote = "API 26+ (manual hotspot API 21–25)",
        ),
    )
    override val snapshot: StateFlow<TransportSnapshot> = _snapshot.asStateFlow()

    override fun isHardwareAvailable(): Boolean =
        wifiManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    override fun requiredPermissions(): List<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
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

        val wm = wifiManager
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || wm == null) {
            updateState(
                TransportState.Error("LocalOnlyHotspot requires Android 8.0+. Enable system hotspot manually."),
            )
            return
        }

        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            updateState(TransportState.PermissionRequired(missing))
            return
        }

        if (reservation != null) {
            val ssid = activeSsid.value.orEmpty()
            updateState(TransportState.Ready("Hotspot active: $ssid"))
            return
        }

        updateState(TransportState.Starting)
        runCatching {
            wm.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    @Suppress("DEPRECATION")
                    override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation?) {
                        reservation = res
                        val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            res?.softApConfiguration?.ssid
                        } else {
                            res?.wifiConfiguration?.SSID
                        }
                        val pass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            res?.softApConfiguration?.passphrase
                        } else {
                            res?.wifiConfiguration?.preSharedKey
                        }
                        activeSsid.value = ssid
                        activePassphrase.value = pass
                        updateState(
                            TransportState.Ready(
                                detail = "Hotspot SSID: ${ssid ?: "Ready"} (local-only, no internet)",
                                endpointAddress = "192.168.43.1",
                                bandMhz = if (wm.is5GHzBandSupported && activeBand != WifiBand.BAND_2_4_GHZ) 5180 else 2437,
                            ),
                        )
                    }

                    override fun onStopped() {
                        reservation = null
                        activeSsid.value = null
                        activePassphrase.value = null
                        if (isEnabled) {
                            updateState(TransportState.Disabled)
                        }
                    }

                    override fun onFailed(reason: Int) {
                        reservation = null
                        val label = when (reason) {
                            ERROR_NO_CHANNEL -> "No Wi-Fi channel available"
                            ERROR_GENERIC -> "Generic hotspot error"
                            ERROR_INCOMPATIBLE_MODE -> "Incompatible Wi-Fi mode (disable tethering first)"
                            ERROR_TETHERING_DISALLOWED -> "Tethering disallowed by policy"
                            else -> "Hotspot failed (code $reason)"
                        }
                        updateState(TransportState.Error(label))
                    }
                },
                mainHandler,
            )
        }.onFailure { err ->
            updateState(TransportState.Error(err.message ?: "Unable to start LocalOnlyHotspot"))
        }
    }

    override suspend fun stop() {
        isEnabled = false
        runCatching { reservation?.close() }
        reservation = null
        activeSsid.value = null
        activePassphrase.value = null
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
        } else if (!hasRequiredPermissions()) {
            updateState(TransportState.PermissionRequired(requiredPermissions()))
        }
    }

    private fun resolveBandLabel(band: WifiBand): String {
        val has5 = wifiManager?.is5GHzBandSupported == true
        return when {
            band == WifiBand.BAND_5_GHZ && has5 -> "5 GHz (OS auto-negotiates)"
            band == WifiBand.AUTO_DUAL && has5 -> "Dual band (OS prefers fastest)"
            else -> "2.4 GHz (OS managed)"
        }
    }

    private fun osVersionNote(): String = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            "LocalOnlyHotspot uses NEARBY_WIFI_DEVICES; SSID/passphrase embedded in QR."
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            "Uses SoftApConfiguration credentials; no internet routing on local hotspot."
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
            "Uses WifiManager.startLocalOnlyHotspot; OS chooses band automatically."
        else ->
            "API 21–25 lacks public hotspot API; use system Hotspot toggle."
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
}
