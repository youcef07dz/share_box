package com.example.transfer.protocol

import com.example.transfer.model.TransferItemKind
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue

/**
 * Lean, zero-copy-friendly binary wire protocol for Share Box.
 *
 * Frame layout (big-endian):
 *   [4 bytes] Magic: 0x53425831 ("SBX1")
 *   [1 byte ] FrameType code
 *   [4 bytes] Stream / Channel ID (0 for control/chat, 1..N for parallel data stripes)
 *   [4 bytes] Payload length in bytes
 *   [N bytes] Payload bytes
 *
 * Performance tuning:
 *  - Reusable 256 KB buffer pool avoids GC churn during multi-GB game asset transfers.
 *  - TCP sockets tuned with TCP_NODELAY and 1 MB send/receive buffers for 5 GHz saturation.
 *  - Single-byte type framing keeps per-file overhead under 20 bytes + UTF-8 metadata.
 */
object BinaryFrameProtocol {
    const val MAGIC: Int = 0x53425831 // "SBX1"
    const val PROTOCOL_VERSION: Int = 1
    const val DEFAULT_CONTROL_PORT: Int = 45800
    const val DEFAULT_DATA_PORT: Int = 45801
    const val CHUNK_SIZE_BYTES: Int = 256 * 1024 // 256 KB
    const val SOCKET_BUFFER_BYTES: Int = 1024 * 1024 // 1 MB
    const val PARALLEL_THRESHOLD_BYTES: Long = 8L * 1024L * 1024L // Stripe files >= 8 MB
    const val MAX_FRAME_PAYLOAD_BYTES: Int = 4 * 1024 * 1024 // 4 MB safety guard

    val BUFFER_POOL = ByteArrayPool(maxBuffers = 12, bufferSize = CHUNK_SIZE_BYTES)

    enum class FrameType(val code: Byte) {
        HELLO(1),
        HELLO_ACK(2),
        FILE_META(10),
        FILE_CHUNK(11),
        FILE_COMPLETE(12),
        FILE_ACK(13),
        CHAT_MSG(20),
        CHAT_ACK(21),
        PING(30),
        PONG(31),
        CANCEL(40),
        ERROR(41);

        companion object {
            fun fromCode(code: Byte): FrameType =
                entries.firstOrNull { it.code == code }
                    ?: throw IOException("Unknown Share Box frame code: $code")
        }
    }

    data class RawFrame(
        val type: FrameType,
        val streamId: Int,
        val payload: ByteArray,
    )

    fun tuneTcpSocket(socket: Socket) {
        runCatching {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.sendBufferSize = SOCKET_BUFFER_BYTES
            socket.receiveBufferSize = SOCKET_BUFFER_BYTES
            socket.soTimeout = 30_000
        }
    }

    fun wrapInput(input: InputStream): DataInputStream =
        DataInputStream(BufferedInputStream(input, CHUNK_SIZE_BYTES))

    fun wrapOutput(output: OutputStream): DataOutputStream =
        DataOutputStream(BufferedOutputStream(output, CHUNK_SIZE_BYTES))

    @Synchronized
    fun writeFrame(
        out: DataOutputStream,
        type: FrameType,
        streamId: Int,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size,
    ) {
        out.writeInt(MAGIC)
        out.writeByte(type.code.toInt())
        out.writeInt(streamId)
        out.writeInt(length)
        if (length > 0) {
            out.write(payload, offset, length)
        }
        out.flush()
    }

    fun readFrame(input: DataInputStream): RawFrame {
        val magic = input.readInt()
        if (magic != MAGIC) {
            throw IOException("Invalid Share Box frame magic: 0x${magic.toString(16)}")
        }
        val type = FrameType.fromCode(input.readByte())
        val streamId = input.readInt()
        val length = input.readInt()
        if (length < 0 || length > MAX_FRAME_PAYLOAD_BYTES) {
            throw IOException("Invalid Share Box frame payload size: $length")
        }
        val payload = ByteArray(length)
        if (length > 0) {
            input.readFully(payload)
        }
        return RawFrame(type = type, streamId = streamId, payload = payload)
    }

    /**
     * Header payload for FILE_META:
     *   transferId (UTF), relativePath (UTF), kind (byte), sizeBytes (long),
     *   mimeType (UTF), obbPackage (UTF), obbVersion (int), streamCount (int), startOffset (long)
     */
    data class FileMetaHeader(
        val transferId: String,
        val relativePath: String,
        val displayName: String,
        val kind: TransferItemKind,
        val sizeBytes: Long,
        val mimeType: String,
        val obbPackageName: String?,
        val obbVersionCode: Int?,
        val streamCount: Int,
        val startOffset: Long = 0L,
    )

    fun encodeFileMeta(meta: FileMetaHeader): ByteArray {
        val baos = java.io.ByteArrayOutputStream(256)
        DataOutputStream(baos).use { dos ->
            dos.writeUTF(meta.transferId)
            dos.writeUTF(meta.relativePath)
            dos.writeUTF(meta.displayName)
            dos.writeByte(meta.kind.wireCode.toInt())
            dos.writeLong(meta.sizeBytes)
            dos.writeUTF(meta.mimeType)
            dos.writeUTF(meta.obbPackageName.orEmpty())
            dos.writeInt(meta.obbVersionCode ?: -1)
            dos.writeInt(meta.streamCount)
            dos.writeLong(meta.startOffset)
        }
        return baos.toByteArray()
    }

    fun decodeFileMeta(bytes: ByteArray): FileMetaHeader {
        DataInputStream(java.io.ByteArrayInputStream(bytes)).use { dis ->
            val transferId = dis.readUTF()
            val relPath = dis.readUTF()
            val displayName = dis.readUTF()
            val kind = TransferItemKind.fromCode(dis.readByte())
            val sizeBytes = dis.readLong()
            val mimeType = dis.readUTF()
            val obbPkg = dis.readUTF().ifEmpty { null }
            val obbVer = dis.readInt().takeIf { it >= 0 }
            val streamCount = dis.readInt().coerceIn(1, 8)
            val startOffset = dis.readLong().coerceAtLeast(0L)
            return FileMetaHeader(
                transferId = transferId,
                relativePath = relPath,
                displayName = displayName,
                kind = kind,
                sizeBytes = sizeBytes,
                mimeType = mimeType,
                obbPackageName = obbPkg,
                obbVersionCode = obbVer,
                streamCount = streamCount,
                startOffset = startOffset,
            )
        }
    }

    /**
     * Header for parallel striped data socket handshake:
     *   token (UTF), transferId (UTF), stripeIndex (int), stripeStart (long), stripeLength (long)
     */
    data class DataStripeHeader(
        val sessionToken: String,
        val transferId: String,
        val stripeIndex: Int,
        val stripeStart: Long,
        val stripeLength: Long,
    )

    fun writeStripeHeader(out: DataOutputStream, header: DataStripeHeader) {
        out.writeInt(MAGIC)
        out.writeUTF(header.sessionToken)
        out.writeUTF(header.transferId)
        out.writeInt(header.stripeIndex)
        out.writeLong(header.stripeStart)
        out.writeLong(header.stripeLength)
        out.flush()
    }

    fun readStripeHeader(input: DataInputStream): DataStripeHeader {
        val magic = input.readInt()
        if (magic != MAGIC) {
            throw IOException("Invalid data stripe magic: 0x${magic.toString(16)}")
        }
        return DataStripeHeader(
            sessionToken = input.readUTF(),
            transferId = input.readUTF(),
            stripeIndex = input.readInt(),
            stripeStart = input.readLong(),
            stripeLength = input.readLong(),
        )
    }

    /**
     * Computes SHA-256 hex incrementally while reading a file stream.
     */
    fun sha256Hex(digest: MessageDigest): String =
        digest.digest().joinToString("") { "%02x".format(it) }

    /**
     * Utility: safely read exact bytes from an input stream without extra allocations.
     */
    fun copyExact(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long,
        buffer: ByteArray,
        digest: MessageDigest? = null,
        onBytes: (Int) -> Unit,
    ) {
        var remaining = expectedBytes
        while (remaining > 0L) {
            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read == -1) throw EOFException("Unexpected EOF with $remaining bytes left")
            output.write(buffer, 0, read)
            digest?.update(buffer, 0, read)
            remaining -= read
            onBytes(read)
        }
        output.flush()
    }
}

class ByteArrayPool(maxBuffers: Int, private val bufferSize: Int) {
    private val queue = ArrayBlockingQueue<ByteArray>(maxBuffers)

    fun borrow(): ByteArray = queue.poll() ?: ByteArray(bufferSize)

    fun recycle(buffer: ByteArray) {
        if (buffer.size == bufferSize) {
            queue.offer(buffer)
        }
    }
}
