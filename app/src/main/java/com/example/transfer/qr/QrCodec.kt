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
 * Ultra-compact offline QR encoder/decoder optimized for low-resolution and blurry cameras.
 *
 * Compact format (~35–48 chars -> large chunky Version 3–4 QR blocks):
 *   SB|<ip>|<port>|<token6>|<5g:1/0>|<shortName>
 *   Example: SB|192.168.49.1|45800|a7f2k9|1|Pixel
 *
 * Also stays backwards-compatible with `sharebox://pair?d=...`, JSON, and raw `ip:port`.
 */
object QrCodec {

    private const val COMPACT_PREFIX = "SB|"
    private const val SCHEME = "sharebox"
    private const val HOST = "pair"
    private const val PARAM_DATA = "d"

    fun encodeCompactPairing(
        hostIp: String,
        controlPort: Int,
        token: String,
        supports5Ghz: Boolean,
        deviceName: String,
    ): String {
        val safeToken = token.filter { it.isLetterOrDigit() }.take(6).ifEmpty { "000000" }
        val shortName = deviceName
            .replace("|", "")
            .trim()
            .take(12)
            .trim()
            .ifEmpty { "Device" }
        val flag5g = if (supports5Ghz) "1" else "0"
        return "$COMPACT_PREFIX$hostIp|$controlPort|$safeToken|$flag5g|$shortName"
    }

    fun encodePairingUri(payload: PairingPayload): String {
        val supports5 = payload.preferredBand != WifiBand.BAND_2_4_GHZ
        return encodeCompactPairing(
            hostIp = payload.hostIp,
            controlPort = payload.controlPort,
            token = payload.sessionToken,
            supports5Ghz = supports5,
            deviceName = payload.deviceName,
        )
    }

    fun decodePairingUri(raw: String): Result<PairingPayload> = runCatching {
        val trimmed = raw.trim()

        // 1. Ultra-compact camera-friendly format: SB|ip|port|token|5g|name
        if (trimmed.startsWith(COMPACT_PREFIX)) {
            val parts = trimmed.split("|")
            require(parts.size >= 5) { "Invalid Share Box QR code" }
            val ip = parts[1].trim()
            val port = parts[2].toIntOrNull() ?: 45800
            val token = parts[3].trim()
            val supports5g = parts[4].trim() == "1"
            val name = parts.getOrNull(5)?.trim().orEmpty().ifEmpty { "Device ($ip)" }
            return@runCatching PairingPayload(
                deviceId = "qr-$ip-$token",
                deviceName = name,
                hostIp = ip,
                controlPort = port,
                dataPort = port + 1,
                sessionToken = token,
                transports = listOf(TransportId.WIFI_DIRECT, TransportId.WIFI_HOTSPOT, TransportId.USB),
                preferredBand = if (supports5g) WifiBand.BAND_5_GHZ else WifiBand.BAND_2_4_GHZ,
            )
        }

        // 2. Legacy sharebox://pair?d=... or JSON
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
            // 3. Direct IPv4[:port] fallback
            val parts = trimmed.split(":")
            val ip = parts[0].trim()
            require(ip.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) {
                "Enter a valid IP address (e.g. 192.168.49.1)"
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

    /**
     * Renders a high-contrast, wide-quiet-zone QR bitmap so even weak/blurry cameras decode it fast.
     */
    fun generateQrBitmap(content: String, sizePx: Int = 640): Bitmap {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, // Fewer modules = MUCH bigger pixels!
            EncodeHintType.MARGIN to 3, // Generous white border for reliable camera lock
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        val dark = Color.BLACK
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
                setHints(
                    mapOf(
                        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                        DecodeHintType.TRY_HARDER to true,
                    ),
                )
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
                setHints(
                    mapOf(
                        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                        DecodeHintType.TRY_HARDER to true,
                    ),
                )
            }
            reader.decode(binaryBitmap).text
        }.getOrNull()
    }
}
