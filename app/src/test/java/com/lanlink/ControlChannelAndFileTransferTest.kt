package com.lanlink

import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferState
import com.lanlink.domain.security.LanCrypto
import com.lanlink.network.control.ControlChannelEngine
import com.lanlink.network.transfer.FileTransferEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Random

class ControlChannelAndFileTransferTest {

    @Test
    fun storeAndForward_queuesWhenOffline_autoFlushesWhenPeerOnline_andDeduplicates() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repoA = InMemoryIdentityTrustRepository("Alex Kato")
        val repoB = InMemoryIdentityTrustRepository("Maya Lin")
        val chatA = InMemoryChatRepository()
        val chatB = InMemoryChatRepository()

        val keysB = repoB.getIdentityKeys()

        val engineA = ControlChannelEngine(repoA, chatA, scope, allowLoopbackForTests = true)
        val engineB = ControlChannelEngine(repoB, chatB, scope, allowLoopbackForTests = true)

        try {
            engineA.startServer("127.0.0.1")

            // Peer B is currently OFFLINE -> message sent by A must persist as QUEUED
            val queuedMsg1 = engineA.sendTextMessage(keysB.deviceId, "First offline queued message")
            val queuedMsg2 = engineA.sendTextMessage(keysB.deviceId, "Second offline queued message")
            assertEquals(MessageStatus.QUEUED, queuedMsg1.status)
            assertEquals(MessageStatus.QUEUED, queuedMsg2.status)

            // Now Peer B comes online on the LAN
            val portB = engineB.startServer("127.0.0.1")
            repoA.upsertDiscoveredPeer(
                deviceId = keysB.deviceId,
                displayName = "Maya Lin",
                deviceTag = "Pixel",
                avatarColor = AvatarColorPreset.EMERALD_TEAL,
                ed25519PublicKeyBase64 = LanCrypto.encodeBase64(keysB.ed25519PublicKey),
                ipAddress = "127.0.0.1",
                controlPort = portB,
                filePort = 0,
                seenAtMs = System.currentTimeMillis()
            )

            // Trigger PeerOnline -> Store-and-forward queue flushes automatically
            engineA.onPeerOnline(keysB.deviceId, "127.0.0.1", portB)

            // Wait up to 3s for delivery & ACK_DELIVERED round-trip
            waitUntil(timeoutMs = 3_000) {
                chatB.snapshotAll().size == 2 &&
                    chatA.getMessage(queuedMsg1.messageId)?.status == MessageStatus.DELIVERED &&
                    chatA.getMessage(queuedMsg2.messageId)?.status == MessageStatus.DELIVERED
            }

            val receivedOnB = chatB.snapshotAll()
            assertEquals(2, receivedOnB.size)
            assertEquals("First offline queued message", receivedOnB[0].textContent)
            assertEquals("Second offline queued message", receivedOnB[1].textContent)

            // Strict UUID deduplication: attempting to re-insert same messageId must return false
            val duplicateInserted = chatB.insertMessageIfAbsent(receivedOnB[0])
            assertEquals(false, duplicateInserted)
            assertEquals(2, chatB.snapshotAll().size)
        } finally {
            engineA.shutdown()
            engineB.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun chunkedFileTransfer_verifiesSha256_andSupportsByteOffsetResume() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tmpDirA = Files.createTempDirectory("lanlink_a").toFile()
        val tmpDirB = Files.createTempDirectory("lanlink_b").toFile()

        val repoA = InMemoryIdentityTrustRepository("Alex Kato")
        val repoB = InMemoryIdentityTrustRepository("Maya Lin")
        val chatA = InMemoryChatRepository()
        val chatB = InMemoryChatRepository()
        val xferRepoA = InMemoryTransferRepository()
        val xferRepoB = InMemoryTransferRepository()
        val storageA = TempDirFileStorage(tmpDirA)
        val storageB = TempDirFileStorage(tmpDirB)

        val keysA = repoA.getIdentityKeys()
        val keysB = repoB.getIdentityKeys()

        val ctrlA = ControlChannelEngine(repoA, chatA, scope, allowLoopbackForTests = true)
        val ctrlB = ControlChannelEngine(repoB, chatB, scope, allowLoopbackForTests = true)
        val fileA = FileTransferEngine(repoA, chatA, xferRepoA, storageA, ctrlA, scope, chunkSizeBytes = 64 * 1024, allowLoopbackForTests = true)
        val fileB = FileTransferEngine(repoB, chatB, xferRepoB, storageB, ctrlB, scope, chunkSizeBytes = 64 * 1024, allowLoopbackForTests = true)

        try {
            val ctrlPortA = ctrlA.startServer("127.0.0.1")
            val ctrlPortB = ctrlB.startServer("127.0.0.1")
            val filePortA = fileA.startServer("127.0.0.1")
            val filePortB = fileB.startServer("127.0.0.1")

            // Register each other and mark A as TRUSTED on B so auto-accept flows smoothly
            repoA.upsertDiscoveredPeer(
                keysB.deviceId, "Maya Lin", "Tab", AvatarColorPreset.EMERALD_TEAL,
                LanCrypto.encodeBase64(keysB.ed25519PublicKey), "127.0.0.1", ctrlPortB, filePortB, System.currentTimeMillis()
            )
            repoB.upsertDiscoveredPeer(
                keysA.deviceId, "Alex Kato", "Phone", AvatarColorPreset.SKY_INDIGO,
                LanCrypto.encodeBase64(keysA.ed25519PublicKey), "127.0.0.1", ctrlPortA, filePortA, System.currentTimeMillis()
            )
            repoB.setPeerTrustState(keysA.deviceId, PeerTrustState.TRUSTED)

            // Create a 384 KB binary file (6 chunks of 64 KB)
            val sourceBytes = ByteArray(384 * 1024).also { Random(42L).nextBytes(it) }
            val sourceFile = File(tmpDirA, "studio_render_4k.bin").apply { writeBytes(sourceBytes) }

            val progress = fileA.sendFile(keysB.deviceId, sourceFile.absolutePath)

            // Wait for end-to-end encrypted chunk transfer + SHA-256 verification
            waitUntil(timeoutMs = 5_000) {
                fileA.activeTransfers.value[progress.transferId]?.state == TransferState.COMPLETED &&
                    fileB.activeTransfers.value[progress.transferId]?.state == TransferState.COMPLETED
            }

            val receivedProgress = fileB.activeTransfers.value[progress.transferId]
            assertNotNull(receivedProgress)
            assertEquals(TransferState.COMPLETED, receivedProgress!!.state)
            assertEquals(sourceBytes.size.toLong(), receivedProgress.bytesTransferred)

            val savedFile = File(receivedProgress.localUri!!)
            assertTrue(savedFile.exists())
            assertArrayEquals(sourceBytes, savedFile.readBytes())

            // Test Byte-Offset Resume:
            // Mark A as NEW on B so transfer pauses in PENDING_APPROVAL, pre-seed first 192 KB in .part,
            // then call acceptIncomingTransfer() -> must resume from offset 196608 and pass SHA-256!
            repoB.setPeerTrustState(keysA.deviceId, PeerTrustState.NEW)
            val resumeSourceFile = File(tmpDirA, "resume_test.bin").apply { writeBytes(sourceBytes) }
            val resumeProgress = fileA.sendFile(keysB.deviceId, resumeSourceFile.absolutePath)

            waitUntil(timeoutMs = 3_000) {
                fileB.activeTransfers.value[resumeProgress.transferId]?.state == TransferState.PENDING_APPROVAL
            }

            // Simulate prior partial download before Wi-Fi drop (exact first 192 KB)
            val partFile = storageB.getPartialTransferFile(resumeProgress.transferId)
            partFile.writeBytes(sourceBytes.copyOfRange(0, 192 * 1024))

            fileB.acceptIncomingTransfer(resumeProgress.transferId)

            waitUntil(timeoutMs = 5_000) {
                fileA.activeTransfers.value[resumeProgress.transferId]?.state == TransferState.COMPLETED &&
                    fileB.activeTransfers.value[resumeProgress.transferId]?.state == TransferState.COMPLETED
            }

            val resumedUri = fileB.activeTransfers.value[resumeProgress.transferId]!!.localUri!!
            assertArrayEquals(sourceBytes, File(resumedUri).readBytes())
        } finally {
            fileA.shutdown()
            fileB.shutdown()
            ctrlA.shutdown()
            ctrlB.shutdown()
            scope.cancel()
            tmpDirA.deleteRecursively()
            tmpDirB.deleteRecursively()
        }
    }

    private suspend fun waitUntil(timeoutMs: Long, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(40L)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", condition())
    }
}
