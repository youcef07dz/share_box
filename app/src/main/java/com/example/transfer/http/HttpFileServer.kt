package com.example.transfer.http

import android.content.Context
import android.net.Uri
import com.example.data.db.ShareBoxDatabase
import com.example.data.db.TransferRecordEntity
import com.example.transfer.model.OutgoingItem
import com.example.transfer.model.TransferDirection
import com.example.transfer.model.TransferItemKind
import com.example.transfer.model.TransferStatus
import com.example.transfer.model.TransportId
import com.example.transfer.protocol.BinaryFrameProtocol
import com.example.transfer.storage.FolderTransferHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class HttpHostState(
    val isRunning: Boolean = false,
    val hostIp: String = "0.0.0.0",
    val port: Int = HttpFileServer.DEFAULT_PORT,
    val hostedItems: List<OutgoingItem> = emptyList(),
    val requestsServed: Int = 0,
    val bytesServed: Long = 0L,
    val uploadedCount: Int = 0,
    val lastError: String? = null,
) {
    val url: String
        get() = "http://$hostIp:$port"
}

/**
 * Lightweight, zero-dependency embedded HTTP/1.1 file host built on [ServerSocket].
 *
 * Lets any browser on the same Wi-Fi, Hotspot, Wi-Fi Direct, or USB-tethered network:
 *  - Browse and download hosted files & folders (`GET /`, `GET /download/<id>`) with Range support.
 *  - Upload files back to this device directly from the browser (`POST /upload?name=...`).
 *  - Inspect hosted items as JSON (`GET /api/files`).
 */
class HttpFileServer(
    private val context: Context,
    private val database: ShareBoxDatabase,
    private val ipProvider: () -> String,
) {
    companion object {
        const val DEFAULT_PORT = 8080
        private const val MAX_PORT_TRIES = 10
        private const val BUFFER_SIZE = 128 * 1024
        private const val MAX_HEADER_BYTES = 16 * 1024
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private val _state = MutableStateFlow(HttpHostState(hostIp = ipProvider()))
    val state: StateFlow<HttpHostState> = _state.asStateFlow()

    fun addHostedItems(items: List<OutgoingItem>) {
        if (items.isEmpty()) return
        _state.update { current ->
            val existingKeys = current.hostedItems.map { "${it.relativePath}:${it.sizeBytes}" }.toSet()
            val fresh = items.filterNot { "${it.relativePath}:${it.sizeBytes}" in existingKeys }
            current.copy(hostedItems = current.hostedItems + fresh)
        }
    }

    fun removeHostedItem(id: String) {
        _state.update { current ->
            current.copy(hostedItems = current.hostedItems.filterNot { it.id == id })
        }
    }

    fun clearHostedItems() {
        _state.update { it.copy(hostedItems = emptyList()) }
    }

    fun refreshHostIp() {
        _state.update { it.copy(hostIp = ipProvider()) }
    }

    fun start(preferredPort: Int = DEFAULT_PORT): Result<Int> {
        if (running.get()) {
            refreshHostIp()
            return Result.success(_state.value.port)
        }

        var boundSocket: ServerSocket? = null
        var boundPort = preferredPort
        var lastEx: Exception? = null

        for (offset in 0 until MAX_PORT_TRIES) {
            val candidate = preferredPort + offset
            try {
                boundSocket = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(candidate))
                }
                boundPort = candidate
                break
            } catch (e: Exception) {
                lastEx = e
            }
        }

        val server = boundSocket ?: run {
            val msg = "Unable to bind HTTP port $preferredPort–${preferredPort + MAX_PORT_TRIES - 1}: ${lastEx?.message}"
            _state.update { it.copy(isRunning = false, lastError = msg) }
            return Result.failure(lastEx ?: IllegalStateException(msg))
        }

        serverSocket = server
        running.set(true)
        _state.update {
            it.copy(
                isRunning = true,
                hostIp = ipProvider(),
                port = boundPort,
                lastError = null,
            )
        }

        acceptJob = scope.launch {
            while (isActive && running.get()) {
                try {
                    val client = server.accept()
                    BinaryFrameProtocol.tuneTcpSocket(client)
                    launch { handleClient(client) }
                } catch (e: Exception) {
                    if (running.get()) {
                        _state.update { it.copy(lastError = e.message) }
                    }
                    break
                }
            }
        }

        return Result.success(boundPort)
    }

    fun stop() {
        running.set(false)
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _state.update { it.copy(isRunning = false) }
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { sock ->
            runCatching {
                val rawIn = BufferedInputStream(sock.getInputStream(), BUFFER_SIZE)
                val out = BufferedOutputStream(sock.getOutputStream(), BUFFER_SIZE)

                val requestLine = readAsciiLine(rawIn) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val fullTarget = parts[1]
                val path = fullTarget.substringBefore("?")
                val query = fullTarget.substringAfter("?", "")

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(rawIn) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase()
                        val value = line.substring(colon + 1).trim()
                        headers[key] = value
                    }
                }

                _state.update { it.copy(requestsServed = it.requestsServed + 1) }

                when {
                    method == "GET" && (path == "/" || path == "/index.html") -> serveIndexHtml(out)
                    method == "GET" && path == "/api/files" -> serveFilesJson(out)
                    (method == "GET" || method == "HEAD") && path.startsWith("/download/") -> {
                        val id = URLDecoder.decode(path.removePrefix("/download/"), "UTF-8")
                        serveDownload(id, headers["range"], method == "HEAD", out)
                    }
                    (method == "POST" || method == "PUT") && path == "/upload" -> {
                        handleRawUpload(rawIn, headers, query, out)
                    }
                    else -> sendTextResponse(out, 404, "Not Found", "text/plain; charset=utf-8", "Not found")
                }
            }
        }
    }

    private fun serveIndexHtml(out: OutputStream) {
        val snapshot = _state.value
        val rowsHtml = if (snapshot.hostedItems.isEmpty()) {
            """<div class="empty">No files shared yet. Add files, folders, or OBBs in Share Box on the phone.</div>"""
        } else {
            snapshot.hostedItems.joinToString("\n") { item ->
                val safeName = escapeHtml(item.displayName)
                val safePath = escapeHtml(item.relativePath)
                val safeKind = escapeHtml(item.kind.label.uppercase())
                val encodedId = URLEncoder.encode(item.id, "UTF-8")
                val sizeLabel = escapeHtml(formatBytes(item.sizeBytes))
                """
                <div class="item">
                  <div class="meta">
                    <div class="name">$safeName</div>
                    <div class="sub"><span class="badge">$safeKind</span> $sizeLabel &middot; $safePath</div>
                  </div>
                  <a class="dl" href="/download/$encodedId">Download</a>
                </div>
                """.trimIndent()
            }
        }

        val html = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>Share Box &mdash; Local File Host</title>
              <style>
                :root { color-scheme: dark; }
                * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
                body { margin: 0; background: #0B1220; color: #EAF0FA; padding: 20px; }
                .wrap { max-width: 720px; margin: 0 auto; }
                .hdr { display: flex; justify-content: space-between; align-items: center; gap: 12px; margin-bottom: 18px; }
                h1 { margin: 0; font-size: 22px; letter-spacing: -0.3px; }
                .pill { font-family: monospace; font-size: 12px; color: #34D399; background: rgba(16,185,129,0.14); border: 1px solid rgba(16,185,129,0.35); padding: 5px 10px; border-radius: 999px; }
                .card { background: #111A2C; border: 1px solid #2A3A57; border-radius: 16px; padding: 16px; margin-bottom: 16px; }
                .item { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 0; border-bottom: 1px solid #1E2C45; }
                .item:last-child { border-bottom: none; padding-bottom: 0; }
                .meta { min-width: 0; flex: 1; }
                .name { font-weight: 600; font-size: 15px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
                .sub { font-size: 12px; color: #93A3BE; margin-top: 3px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
                .badge { background: rgba(11,87,208,0.28); color: #60A5FA; font-family: monospace; font-size: 10px; padding: 2px 6px; border-radius: 5px; margin-right: 4px; }
                .dl { text-decoration: none; background: #0B57D0; color: #fff; font-weight: 600; font-size: 13px; padding: 9px 14px; border-radius: 10px; white-space: nowrap; }
                .dl:hover { background: #1967E2; }
                .empty { text-align: center; color: #93A3BE; padding: 24px 8px; font-size: 14px; }
                .upload-row { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
                input[type=file] { flex: 1; min-width: 180px; color: #CBD5E1; font-size: 13px; }
                button { background: #059669; color: #fff; border: none; padding: 10px 16px; border-radius: 10px; font-weight: 600; cursor: pointer; }
                #status { font-size: 12px; color: #22D3EE; margin-top: 8px; font-family: monospace; }
              </style>
            </head>
            <body>
              <div class="wrap">
                <div class="hdr">
                  <h1>Share Box Host</h1>
                  <div class="pill">${escapeHtml(snapshot.hostIp)}:${snapshot.port}</div>
                </div>
                <div class="card">
                  <div style="font-weight:600;margin-bottom:8px;">Shared Files (${snapshot.hostedItems.size})</div>
                  $rowsHtml
                </div>
                <div class="card">
                  <div style="font-weight:600;margin-bottom:8px;">Send a File to Phone</div>
                  <div class="upload-row">
                    <input type="file" id="picker" multiple />
                    <button type="button" onclick="uploadFiles()">Upload</button>
                  </div>
                  <div id="status"></div>
                </div>
              </div>
              <script>
                async function uploadFiles() {
                  const input = document.getElementById('picker');
                  const status = document.getElementById('status');
                  if (!input.files.length) { status.textContent = 'Select a file first.'; return; }
                  for (const file of input.files) {
                    status.textContent = 'Uploading ' + file.name + '...';
                    const res = await fetch('/upload?name=' + encodeURIComponent(file.name), {
                      method: 'PUT',
                      headers: { 'X-File-Name': encodeURIComponent(file.name) },
                      body: file
                    });
                    if (!res.ok) { status.textContent = 'Upload failed: ' + file.name; return; }
                  }
                  status.textContent = 'Uploaded ' + input.files.length + ' file(s) to phone.';
                  input.value = '';
                }
              </script>
            </body>
            </html>
        """.trimIndent()

        sendTextResponse(out, 200, "OK", "text/html; charset=utf-8", html)
    }

    private fun serveFilesJson(out: OutputStream) {
        val arr = JSONArray()
        _state.value.hostedItems.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.displayName)
                    put("relativePath", item.relativePath)
                    put("sizeBytes", item.sizeBytes)
                    put("kind", item.kind.name)
                    put("downloadUrl", "/download/${URLEncoder.encode(item.id, "UTF-8")}")
                },
            )
        }
        sendTextResponse(out, 200, "OK", "application/json; charset=utf-8", arr.toString())
    }

    private fun serveDownload(
        id: String,
        rangeHeader: String?,
        headOnly: Boolean,
        out: OutputStream,
    ) {
        val item = _state.value.hostedItems.firstOrNull { it.id == id }
        val uri = item?.uri
        if (item == null || uri == null) {
            sendTextResponse(out, 404, "Not Found", "text/plain; charset=utf-8", "File not found")
            return
        }

        val totalSize = item.sizeBytes
        var start = 0L
        var end = if (totalSize > 0L) totalSize - 1L else 0L
        var isPartial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=") && totalSize > 0L) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(",")
            val rangeParts = spec.split("-")
            val reqStart = rangeParts.getOrNull(0)?.toLongOrNull()
            val reqEnd = rangeParts.getOrNull(1)?.toLongOrNull()
            if (reqStart != null && reqStart in 0L until totalSize) {
                start = reqStart
                end = (reqEnd ?: (totalSize - 1L)).coerceIn(start, totalSize - 1L)
                isPartial = true
            }
        }

        val contentLength = if (totalSize > 0L) (end - start + 1L) else -1L
        val safeDownloadName = item.displayName.replace("\"", "_")
        val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"

        val headerBuilder = StringBuilder().apply {
            append("$statusLine\r\n")
            append("Content-Type: ${item.mimeType.ifBlank { "application/octet-stream" }}\r\n")
            append("Content-Disposition: attachment; filename=\"$safeDownloadName\"\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (isPartial) {
                append("Content-Range: bytes $start-$end/$totalSize\r\n")
            }
            if (contentLength >= 0L) {
                append("Content-Length: $contentLength\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        out.write(headerBuilder.toString().toByteArray(Charsets.US_ASCII))
        out.flush()

        if (headOnly) return

        val stream = openItemStream(uri) ?: return
        val buffer = ByteArray(BUFFER_SIZE)
        var sentTotal = 0L
        stream.use { input ->
            var skipRemaining = start
            while (skipRemaining > 0L) {
                val skipped = input.skip(skipRemaining)
                if (skipped <= 0L) {
                    if (input.read() == -1) break
                    skipRemaining--
                } else {
                    skipRemaining -= skipped
                }
            }

            var remaining = if (contentLength >= 0L) contentLength else Long.MAX_VALUE
            while (remaining > 0L) {
                val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read == -1) break
                out.write(buffer, 0, read)
                remaining -= read
                sentTotal += read
            }
            out.flush()
        }

        _state.update { it.copy(bytesServed = it.bytesServed + sentTotal) }
    }

    private suspend fun handleRawUpload(
        input: InputStream,
        headers: Map<String, String>,
        query: String,
        out: OutputStream,
    ) {
        val rawNameFromQuery = query.split("&")
            .firstOrNull { it.startsWith("name=") }
            ?.removePrefix("name=")
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        val rawNameFromHeader = headers["x-file-name"]
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        val rawName = (rawNameFromQuery ?: rawNameFromHeader ?: "upload_${System.currentTimeMillis()}.bin")
        val safePath = FolderTransferHelper.sanitizeRelativePath(rawName)
        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L

        val baseDir = File(context.filesDir, "received")
        val targetFile = FolderTransferHelper.prepareReceiverFile(baseDir, safePath)
        val buffer = ByteArray(BUFFER_SIZE)
        var written = 0L

        FileOutputStream(targetFile).use { fos ->
            if (contentLength >= 0L) {
                var remaining = contentLength
                while (remaining > 0L) {
                    val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                    val read = input.read(buffer, 0, toRead)
                    if (read == -1) break
                    fos.write(buffer, 0, read)
                    remaining -= read
                    written += read
                }
            } else {
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    fos.write(buffer, 0, read)
                    written += read
                }
            }
            fos.flush()
        }

        val now = System.currentTimeMillis()
        database.transferRecords().upsert(
            TransferRecordEntity(
                id = UUID.randomUUID().toString(),
                peerId = "browser-client",
                peerName = "Web Browser",
                name = targetFile.name,
                relativePath = safePath,
                kind = if (targetFile.name.endsWith(".obb", true)) TransferItemKind.OBB.name
                else if (targetFile.name.endsWith(".apk", true)) TransferItemKind.APK.name
                else TransferItemKind.FILE.name,
                direction = TransferDirection.RECEIVE.name,
                transportId = TransportId.WIFI_HOTSPOT.name,
                bandLabel = "HTTP",
                totalBytes = written,
                transferredBytes = written,
                status = TransferStatus.COMPLETED.name,
                localUriOrPath = targetFile.absolutePath,
                sha256Verified = null,
                errorMessage = null,
                obbPackageName = null,
                createdAtMs = now,
                completedAtMs = now,
            ),
        )

        _state.update {
            it.copy(
                uploadedCount = it.uploadedCount + 1,
                bytesServed = it.bytesServed + written,
            )
        }

        sendTextResponse(out, 200, "OK", "application/json; charset=utf-8", """{"ok":true,"bytes":$written}""")
    }

    private fun openItemStream(uri: Uri): InputStream? {
        return runCatching {
            if (uri.scheme == "file") {
                File(uri.path ?: return null).inputStream()
            } else {
                context.contentResolver.openInputStream(uri)
            }
        }.getOrNull()
    }

    private fun sendTextResponse(
        out: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder(128)
        var count = 0
        while (count < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            count++
        }
        return sb.toString()
    }

    private fun escapeHtml(raw: String): String =
        raw.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var idx = 0
        while (v >= 1024.0 && idx < units.lastIndex) {
            v /= 1024.0
            idx++
        }
        return if (idx == 0) "$bytes B" else "%.1f %s".format(v, units[idx])
    }
}
