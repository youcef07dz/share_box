package com.example.transfer.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.example.transfer.protocol.BinaryFrameProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class NearbyDevice(
    val id: String,
    val name: String,
    val hostIp: String,
    val port: Int = BinaryFrameProtocol.DEFAULT_CONTROL_PORT,
    val supports5Ghz: Boolean = false,
    val source: NearbySource = NearbySource.LAN_NSD,
    val p2pAddress: String? = null,
)

enum class NearbySource(val label: String) {
    LAN_NSD("Wi-Fi"),
    WIFI_DIRECT("Wi-Fi Direct"),
}

/**
 * Real zero-camera nearby device discovery using Android's platform [NsdManager] (mDNS `_sharebox._tcp.`).
 *
 * Works over shared Wi-Fi, Hotspot, Wi-Fi Direct group networks, and USB tethering without
 * requiring a camera, cloud server, or Location permission on any Android version.
 */
class NearbyDiscovery(context: Context) {
    companion object {
        const val SERVICE_TYPE = "_sharebox._tcp."
    }

    private val nsdManager: NsdManager? = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registeredServiceName: String? = null

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _discovered = MutableStateFlow<List<NearbyDevice>>(emptyList())
    val discovered: StateFlow<List<NearbyDevice>> = _discovered.asStateFlow()

    fun registerReceiver(
        deviceName: String,
        port: Int,
        supports5Ghz: Boolean,
        token: String,
    ) {
        val manager = nsdManager ?: return
        unregisterReceiver()

        val shortName = deviceName.replace(Regex("[^a-zA-Z0-9 _-]"), "").trim().take(18).ifEmpty { "ShareBox" }
        val info = NsdServiceInfo().apply {
            serviceName = "SB-$shortName-${token.take(4)}"
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("name", shortName)
            setAttribute("5g", if (supports5Ghz) "1" else "0")
            setAttribute("tok", token.take(6))
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = serviceInfo.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun unregisterReceiver() {
        val manager = nsdManager ?: return
        val listener = registrationListener ?: return
        runCatching { manager.unregisterService(listener) }
        registrationListener = null
        registeredServiceName = null
    }

    fun startScanning() {
        val manager = nsdManager ?: return
        stopScanning()
        _discovered.value = emptyList()
        _isScanning.value = true

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _isScanning.value = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("sharebox", ignoreCase = true)) return
                if (service.serviceName == registeredServiceName) return
                resolveService(manager, service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _discovered.update { list -> list.filterNot { it.id == "nsd-${service.serviceName}" } }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _isScanning.value = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isScanning.value = false
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isScanning.value = false
            }
        }
        discoveryListener = listener
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            _isScanning.value = false
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveService(manager: NsdManager, service: NsdServiceInfo) {
        runCatching {
            manager.resolveService(
                service,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val ip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            serviceInfo.hostAddresses.firstOrNull { it.address.size == 4 }?.hostAddress
                                ?: serviceInfo.host?.hostAddress
                        } else {
                            serviceInfo.host?.hostAddress
                        } ?: return
                        val attrName = serviceInfo.attributes["name"]?.let { String(it, Charsets.UTF_8) }
                            ?: serviceInfo.serviceName.removePrefix("SB-")
                        val attr5g = serviceInfo.attributes["5g"]?.let { String(it, Charsets.UTF_8) == "1" } ?: false
                        val device = NearbyDevice(
                            id = "nsd-${serviceInfo.serviceName}",
                            name = attrName.ifBlank { ip },
                            hostIp = ip,
                            port = serviceInfo.port,
                            supports5Ghz = attr5g,
                            source = NearbySource.LAN_NSD,
                        )
                        _discovered.update { list ->
                            (list.filterNot { it.id == device.id || it.hostIp == device.hostIp }) + device
                        }
                    }
                },
            )
        }
    }

    fun stopScanning() {
        val manager = nsdManager ?: return
        val listener = discoveryListener ?: return
        runCatching { manager.stopServiceDiscovery(listener) }
        discoveryListener = null
        _isScanning.value = false
    }
}
