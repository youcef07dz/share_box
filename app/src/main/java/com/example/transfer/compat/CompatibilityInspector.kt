package com.example.transfer.compat

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.example.transfer.model.CompatibilityEntry
import com.example.transfer.model.DeviceCapabilitiesSnapshot
import com.example.transfer.transport.TransportManager

/**
 * Inspects real device hardware, OS version, battery/Doze state, and required permissions
 * across Android 5.0 (API 21) through Android 17 (API 37).
 */
object CompatibilityInspector {

    fun inspect(context: Context, transportManager: TransportManager): DeviceCapabilitiesSnapshot {
        val sdk = Build.VERSION.SDK_INT
        val pm = context.packageManager
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val bt = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

        val hasWifiDirect = pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
        val supports5Ghz = wifi?.is5GHzBandSupported == true
        val supportsHotspot = sdk >= Build.VERSION_CODES.O
        val hasBluetooth = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) && bt != null
        val bluetoothEnabled = runCatching { bt?.isEnabled == true }.getOrDefault(false)
        val hasUsbHost = pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
        val hasUsbAccessory = pm.hasSystemFeature(PackageManager.FEATURE_USB_ACCESSORY)
        val usbIfaces = transportManager.usb.findUsbNetworkInterfaces().map { "${it.first}: ${it.second}" }
        val localIps = transportManager.getLocalIpv4Addresses().map { "${it.first}: ${it.second}" }

        val isPowerSave = power?.isPowerSaveMode == true
        val isIgnoringBatteryOpt = if (sdk >= Build.VERSION_CODES.M) {
            power?.isIgnoringBatteryOptimizations(context.packageName) == true
        } else {
            true
        }
        val isDeviceIdle = if (sdk >= Build.VERSION_CODES.M) {
            power?.isDeviceIdleMode == true
        } else {
            false
        }

        val missingPerms = requiredRuntimePermissions(sdk).filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }

        val matrix = buildCompatibilityMatrix(
            sdk = sdk,
            hasWifiDirect = hasWifiDirect,
            supports5Ghz = supports5Ghz,
            supportsHotspot = supportsHotspot,
            hasUsb = hasUsbHost || hasUsbAccessory,
        )

        return DeviceCapabilitiesSnapshot(
            sdkInt = sdk,
            releaseName = Build.VERSION.RELEASE ?: "Unknown",
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            hasWifiDirect = hasWifiDirect,
            supports5Ghz = supports5Ghz,
            supportsLocalOnlyHotspot = supportsHotspot,
            hasBluetooth = hasBluetooth,
            bluetoothEnabled = bluetoothEnabled,
            hasUsbHost = hasUsbHost,
            hasUsbAccessory = hasUsbAccessory,
            usbNetworkInterfaces = usbIfaces,
            localIpv4Addresses = localIps,
            isPowerSaveMode = isPowerSave,
            isIgnoringBatteryOptimizations = isIgnoringBatteryOpt,
            isDeviceIdleMode = isDeviceIdle,
            missingPermissions = missingPerms,
            compatibilityMatrix = matrix,
        )
    }

    fun requiredRuntimePermissions(sdk: Int = Build.VERSION.SDK_INT): List<String> = buildList {
        if (sdk >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.POST_NOTIFICATIONS)
        } else if (sdk >= Build.VERSION_CODES.M) {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (sdk >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        add(Manifest.permission.CAMERA)
    }

    fun buildCompatibilityMatrix(
        sdk: Int,
        hasWifiDirect: Boolean,
        supports5Ghz: Boolean,
        supportsHotspot: Boolean,
        hasUsb: Boolean,
    ): List<CompatibilityEntry> = listOf(
        CompatibilityEntry(
            apiRange = "API 21–25 (5.0–7.1)",
            feature = "Baseline P2P & Bluetooth",
            behavior = "Wi-Fi Direct, Bluetooth RFCOMM, SAF folders, and USB detection work. LocalOnlyHotspot is absent.",
            supportedOnThisDevice = hasWifiDirect,
            limitation = "No public hotspot creation API; this Compose build ships minSdk 24 (API 21 core transport logic is guarded).",
        ),
        CompatibilityEntry(
            apiRange = "API 26–28 (8.0–9.0)",
            feature = "LocalOnlyHotspot & Notification Channels",
            behavior = "App-managed isolated Wi-Fi hotspot via startLocalOnlyHotspot() and silent progress channel.",
            supportedOnThisDevice = supportsHotspot && sdk >= Build.VERSION_CODES.O,
            limitation = "Local hotspot provides zero internet routing; OS selects band automatically.",
        ),
        CompatibilityEntry(
            apiRange = "API 29 (Android 10)",
            feature = "5 GHz Wi-Fi Direct Hint & Low-Latency WifiLock",
            behavior = "WifiP2pConfig.Builder.setGroupOperatingBand(5 GHz) and WIFI_MODE_FULL_LOW_LATENCY.",
            supportedOnThisDevice = sdk >= Build.VERSION_CODES.Q && supports5Ghz,
            limitation = if (!supports5Ghz) "Device radio reports 2.4 GHz only." else null,
        ),
        CompatibilityEntry(
            apiRange = "API 30 (Android 11)",
            feature = "Scoped Storage & OBB Restriction",
            behavior = "Direct writes to Android/obb/<other.pkg> are blocked. Uses SAF tree picker workaround.",
            supportedOnThisDevice = sdk >= Build.VERSION_CODES.R,
            limitation = "Cannot silently write another app's OBB folder without user grant.",
        ),
        CompatibilityEntry(
            apiRange = "API 31–32 (12–12L)",
            feature = "Granular Bluetooth Permissions",
            behavior = "Replaces legacy BLUETOOTH/ADMIN with BLUETOOTH_CONNECT, SCAN (neverForLocation), ADVERTISE.",
            supportedOnThisDevice = sdk >= Build.VERSION_CODES.S,
        ),
        CompatibilityEntry(
            apiRange = "API 33 (Android 13)",
            feature = "NEARBY_WIFI_DEVICES & POST_NOTIFICATIONS",
            behavior = "Removes Location requirement for Wi-Fi P2P/Hotspot. Notification permission needed for ongoing UI.",
            supportedOnThisDevice = sdk >= Build.VERSION_CODES.TIRAMISU,
            limitation = "DocumentsUI blocks picking Android/obb directly; OBBs stage safely inside app storage for export.",
        ),
        CompatibilityEntry(
            apiRange = "API 34–37 (14–17)",
            feature = "Typed Foreground Services & Background Caps",
            behavior = "Declares connectedDevice|dataSync foregroundServiceType; checkpoints progress before OS timeouts.",
            supportedOnThisDevice = sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            limitation = "dataSync FGS has a 6-hour budget on Android 15+; connectedDevice stays exempt while peer link is active.",
        ),
        CompatibilityEntry(
            apiRange = "All APIs (USB)",
            feature = "USB RNDIS / Host / Accessory",
            behavior = "Prefers USB tethering network interface (rndis0/usb0/eth0) for multi-stream TCP transfers.",
            supportedOnThisDevice = hasUsb,
            limitation = "MTP does not expose raw app sockets; enable USB Tethering for peak wired speed.",
        ),
    )

    fun permissionFriendlyName(permission: String): String = when (permission) {
        Manifest.permission.NEARBY_WIFI_DEVICES -> "Nearby Wi-Fi Devices"
        Manifest.permission.POST_NOTIFICATIONS -> "Notifications (FGS progress)"
        Manifest.permission.ACCESS_FINE_LOCATION -> "Location (pre-API 33 Wi-Fi P2P)"
        Manifest.permission.BLUETOOTH_CONNECT -> "Bluetooth Connect"
        Manifest.permission.BLUETOOTH_SCAN -> "Bluetooth Scan"
        Manifest.permission.BLUETOOTH_ADVERTISE -> "Bluetooth Advertise"
        Manifest.permission.CAMERA -> "Camera (QR Scanner)"
        else -> permission.substringAfterLast('.')
    }
}
