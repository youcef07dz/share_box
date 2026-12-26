package com.example

import com.example.transfer.model.TransferItemKind
import com.example.transfer.protocol.BinaryFrameProtocol
import com.example.transfer.storage.FolderTransferHelper
import com.example.transfer.storage.ObbTransferHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class ShareBoxCoreTest {

    @Test
    fun obbParser_recognizesMainAndPatchBundles() {
        val main = ObbTransferHelper.parseObbFileName("main.1045.com.studio.racer.obb")
        assertNotNull(main)
        assertEquals("main", main?.type)
        assertEquals(1045, main?.versionCode)
        assertEquals("com.studio.racer", main?.packageName)
        assertEquals(
            "Android/obb/com.studio.racer/main.1045.com.studio.racer.obb",
            main?.targetRelativeInstallPath,
        )

        val patch = ObbTransferHelper.parseObbFileName("patch.22.org.example.rpg_world.obb")
        assertNotNull(patch)
        assertEquals("patch", patch?.type)
        assertEquals(22, patch?.versionCode)

        assertNull(ObbTransferHelper.parseObbFileName("random_game_file.obb"))
        assertNull(ObbTransferHelper.parseObbFileName("main.abc.com.foo.bar.obb"))
    }

    @Test
    fun folderSanitizer_blocksTraversalAndInvalidCharacters() {
        val sanitized = FolderTransferHelper.sanitizeRelativePath("../../etc/passwd\u0000")
        assertEquals("etc/passwd", sanitized)

        val windowsPath = FolderTransferHelper.sanitizeRelativePath("Games\\My:Pack\\data?.bin")
        assertEquals("Games/My_Pack/data_.bin", windowsPath)

        val emptyPath = FolderTransferHelper.sanitizeRelativePath("/../../.")
        assertEquals("received_file", emptyPath)
    }

    @Test
    fun binaryProtocol_roundTripsFileMetaAndStripeHeader() {
        val meta = BinaryFrameProtocol.FileMetaHeader(
            transferId = "tx-999",
            relativePath = "Games/Racer/main.12.com.racer.obb",
            displayName = "main.12.com.racer.obb",
            kind = TransferItemKind.OBB,
            sizeBytes = 1_500_000_000L,
            mimeType = "application/octet-stream",
            obbPackageName = "com.racer",
            obbVersionCode = 12,
            streamCount = 4,
            startOffset = 0L,
        )
        val encodedMeta = BinaryFrameProtocol.encodeFileMeta(meta)
        val baos = ByteArrayOutputStream()
        BinaryFrameProtocol.writeFrame(
            out = DataOutputStream(baos),
            type = BinaryFrameProtocol.FrameType.FILE_META,
            streamId = 0,
            payload = encodedMeta,
        )
        val frame = BinaryFrameProtocol.readFrame(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
        assertEquals(BinaryFrameProtocol.FrameType.FILE_META, frame.type)
        val decoded = BinaryFrameProtocol.decodeFileMeta(frame.payload)
        assertEquals(meta, decoded)

        val stripeOut = ByteArrayOutputStream()
        val stripe = BinaryFrameProtocol.DataStripeHeader(
            sessionToken = "abc123",
            transferId = "tx-999",
            stripeIndex = 2,
            stripeStart = 750_000_000L,
            stripeLength = 375_000_000L,
        )
        BinaryFrameProtocol.writeStripeHeader(DataOutputStream(stripeOut), stripe)
        val decodedStripe = BinaryFrameProtocol.readStripeHeader(DataInputStream(ByteArrayInputStream(stripeOut.toByteArray())))
        assertEquals(stripe, decodedStripe)
        assertTrue(BinaryFrameProtocol.CHUNK_SIZE_BYTES == 256 * 1024)
    }

    @Test
    fun compactQr_roundTripsShortCameraFriendlyFormat() {
        val compact = com.example.transfer.qr.QrCodec.encodeCompactPairing(
            hostIp = "192.168.49.1",
            controlPort = 45800,
            token = "abcdef1234",
            supports5Ghz = true,
            deviceName = "Pixel 9 Pro XL",
        )
        assertEquals("SB|192.168.49.1|45800|abcdef|1|Pixel 9 Pro", compact)
        assertTrue(compact.length <= 50)

        val decoded = com.example.transfer.qr.QrCodec.decodePairingUri(compact).getOrThrow()
        assertEquals("192.168.49.1", decoded.hostIp)
        assertEquals(45800, decoded.controlPort)
        assertEquals(45801, decoded.dataPort)
        assertEquals("abcdef", decoded.sessionToken)
        assertEquals(com.example.transfer.model.WifiBand.BAND_5_GHZ, decoded.preferredBand)
        assertEquals("Pixel 9 Pro", decoded.deviceName)
    }
}
