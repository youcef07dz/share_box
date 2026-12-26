package com.example.transfer.qr

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import com.example.transfer.model.PairingPayload
import com.example.transfer.model.TransportId
import com.example.transfer.model.WifiBand
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONArray
import org.json.JSONObject

/**
 * Offline QR encoding/decoding using `com.google.zxing:core` (~600 KB, zero Play Services dependency).
 * Works identically from API 21–37 including offline and de-Googled devices.
 *
 * Wire URI format:
 *   sharebox://pair?d=<base64url-encoded compact JSON>
 */
object QrCodec {

    private const val SCHEME = "sharebox"
    private const val HOST = "pair"
    private const val PARAM_DATA = "d"

    fun encodePairingUri(payload: PairingPayload): String {
        val json = JSONObject().apply {
            put("v", payload.version)
            put("id", payload.deviceId)
            put("n", payload.deviceName)
            put("ip", payload.hostIp)
            put("cp", payload.controlPort)
            put("dp", payload.dataPort)
            put("tok", payload.sessionToken)
            put("tr", JSONArray(payload.transports.map { it.name }))
            put("b", payload.preferredBand.name)
            payload.hotspotSsid?.let { put("ssid", it) }
            payload.hotspotPassword?.let { put("pwd", it) }
            payload.bluetoothAddress?.let { put("bt", it) }
            put("ts", payload.timestampMs)
        }
        val encoded = Base64.encodeToString(
            json.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        return "$SCHEME://$HOST?$PARAM_DATA=$encoded"
    }

    fun decodePairingUri(raw: String): Result<PairingPayload> = runCatching {
        val trimmed = raw.trim()
        val jsonStr = if (trimmed.startsWith("$SCHEME://", ignoreCase = true)) {
            val uri = Uri.parse(trimmed)
            val encoded = uri.getQueryParameter(PARAM_DATA)
                ?: error("Missing pairing payload parameter")
            String(
                Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
                Charsets.UTF_8,
            )
        } else if (trimmed.startsWith("{")) {
            trimmed
        } else {
            // Support direct "ip:port" quick entry as fallback
            val parts = trimmed.split(":")
            val ip = parts[0].trim()
            require(ip.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) {
                "Enter a sharebox:// URI or valid IPv4[:port]"
            }
            val port = parts.getOrNull(1)?.toIntOrNull() ?: 45800
            return@runCatching PairingPayload(
                deviceId = "direct-$ip",
                deviceName = "Device ($ip)",
                hostIp = ip,
                controlPort = port,
                dataPort = port + 1,
                sessionToken = "direct",
                transports = listOf(TransportId.WIFI_DIRECT, TransportId.WIFI_HOTSPOT, TransportId.USB),
                preferredBand = WifiBand.AUTO_DUAL,
            )
        }

        val json = JSONObject(jsonStr)
        val transportsArr = json.optJSONArray("tr")
        val transports = buildList {
            if (transportsArr != null) {
                for (i in 0 until transportsArr.length()) {
                    TransportId.entries.firstOrNull { it.name == transportsArr.optString(i) }?.let(::add)
                }
            }
            if (isEmpty()) add(TransportId.WIFI_DIRECT)
        }
        val band = WifiBand.entries.firstOrNull { it.name == json.optString("b") } ?: WifiBand.AUTO_DUAL

        PairingPayload(
            version = json.optInt("v", 1),
            deviceId = json.getString("id"),
            deviceName = json.optString("n", "Share Box Device"),
            hostIp = json.getString("ip"),
            controlPort = json.optInt("cp", 45800),
            dataPort = json.optInt("dp", 45801),
            sessionToken = json.optString("tok", ""),
            transports = transports,
            preferredBand = band,
            hotspotSsid = json.optString("ssid").ifEmpty { null },
            hotspotPassword = json.optString("pwd").ifEmpty { null },
            bluetoothAddress = json.optString("bt").ifEmpty { null },
            timestampMs = json.optLong("ts", System.currentTimeMillis()),
        )
    }

    fun generateQrBitmap(content: String, sizePx: Int = 640): Bitmap {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        val dark = Color.rgb(11, 18, 32)
        val light = Color.WHITE
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix.get(x, y)) dark else light
            }
        }
        return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }

    fun decodeFromYuvPlane(
        yPlaneData: ByteArray,
        width: Int,
        height: Int,
    ): String? {
        return runCatching {
            val source = PlanarYUVLuminanceSource(
                yPlaneData,
                width,
                height,
                0,
                0,
                width,
                height,
                false,
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val reader = MultiFormatReader().apply {
                setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
            }
            reader.decode(bitmap).text
        }.getOrNull()
    }

    fun decodeFromBitmap(bitmap: Bitmap): String? {
        return runCatching {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
            val binaryBitmap = BinaryBitmap(HybridBinarizer(source))
            val reader = MultiFormatReader().apply {
                setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
            }
            reader.decode(binaryBitmap).text
        }.getOrNull()
    }
}
