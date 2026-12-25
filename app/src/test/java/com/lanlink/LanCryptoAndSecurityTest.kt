package com.lanlink

import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.security.LanAddressValidator
import com.lanlink.domain.security.LanCrypto
import com.lanlink.network.call.LanIceFilter
import com.lanlink.network.media.VoiceNoteEngine
import com.lanlink.network.security.EncryptedLanSocket
import com.lanlink.network.security.LanSecurityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class LanCryptoAndSecurityTest {

    @Test
    fun deviceId_isDeterministicFromEd25519PublicKey() {
        val keys = LanCrypto.generateIdentityKeys()
        assertTrue(keys.deviceId.matches(Regex("^LN-[0-9A-F]{4}-[0-9A-F]{4}$")))
        assertEquals(keys.deviceId, LanCrypto.deriveShortDeviceId(keys.ed25519PublicKey))

        val restored = LanCrypto.fromKeyBytes(
            instanceUuid = keys.instanceUuid,
            ed25519PublicKey = keys.ed25519PublicKey,
            ed25519PrivateKey = keys.ed25519PrivateKey
        )
        assertEquals(keys.deviceId, restored.deviceId)
        assertEquals(keys.publicKeyFingerprintHex, restored.publicKeyFingerprintHex)
    }

    @Test
    fun ed25519_and_aesGcm_rejectTampering() {
        val keys = LanCrypto.generateIdentityKeys()
        val payload = "LanLink local payload".toByteArray()
        val sig = LanCrypto.signEd25519(keys.ed25519PrivateKey, payload)
        assertTrue(LanCrypto.verifyEd25519(keys.ed25519PublicKey, payload, sig))
        assertFalse(LanCrypto.verifyEd25519(keys.ed25519PublicKey, "tampered".toByteArray(), sig))

        val (pubA, privA) = LanCrypto.generateEphemeralX25519KeyPair()
        val (pubB, privB) = LanCrypto.generateEphemeralX25519KeyPair()
        val secretA = LanCrypto.computeX25519SharedSecret(privA, pubB)
        val secretB = LanCrypto.computeX25519SharedSecret(privB, pubA)
        assertArrayEquals(secretA, secretB)

        val sessionKeys = LanCrypto.deriveSessionKeys(secretA, LanCrypto.sha256("transcript".toByteArray()))
        val nonce = LanCrypto.buildNonce(1, 0L)
        val ciphertext = LanCrypto.encryptAesGcm(sessionKeys.clientToServerKey, nonce, payload)
        val decrypted = LanCrypto.decryptAesGcm(sessionKeys.clientToServerKey, nonce, ciphertext)
        assertArrayEquals(payload, decrypted)

        // Flip 1 bit in ciphertext -> AES-GCM tag verification must fail
        ciphertext[0] = (ciphertext[0].toInt() xor 0x01).toByte()
        var threw = false
        try {
            LanCrypto.decryptAesGcm(sessionKeys.clientToServerKey, nonce, ciphertext)
        } catch (_: Exception) {
            threw = true
        }
        assertTrue("Tampered AES-GCM ciphertext must throw", threw)
    }

    @Test
    fun lanAddressValidator_and_iceFilter_enforceZeroInternetPolicy() {
        // Allowed private RFC 1918 & link-local LAN addresses
        assertTrue(LanAddressValidator.isAllowedLanIpv4("192.168.1.42"))
        assertTrue(LanAddressValidator.isAllowedLanIpv4("10.0.0.15"))
        assertTrue(LanAddressValidator.isAllowedLanIpv4("172.16.4.99"))
        assertTrue(LanAddressValidator.isAllowedLanIpv4("169.254.12.34"))

        // Rejected public & non-LAN addresses
        assertFalse(LanAddressValidator.isAllowedLanIpv4("8.8.8.8"))
        assertFalse(LanAddressValidator.isAllowedLanIpv4("1.1.1.1"))
        assertFalse(LanAddressValidator.isAllowedLanIpv4("172.32.0.1"))
        assertFalse(LanAddressValidator.isAllowedLanIpv4("127.0.0.1", allowLoopbackForTests = false))

        // WebRTC ICE filter: allows local host candidates, blocks srflx (STUN), relay (TURN), and public IPs
        val validLanHost = "candidate:842163049 1 udp 1677729535 192.168.1.42 54321 typ host generation 0"
        val stunCandidate = "candidate:842163049 1 udp 1677729535 192.168.1.42 54321 typ srflx raddr 192.168.1.42 rport 54321"
        val turnCandidate = "candidate:842163049 1 udp 1677729535 192.168.1.42 54321 typ relay raddr 192.168.1.42 rport 54321"
        val publicHost = "candidate:842163049 1 udp 1677729535 203.0.113.10 54321 typ host generation 0"

        assertTrue(LanIceFilter.isLocalLanHostCandidate(validLanHost))
        assertFalse(LanIceFilter.isLocalLanHostCandidate(stunCandidate))
        assertFalse(LanIceFilter.isLocalLanHostCandidate(turnCandidate))
        assertFalse(LanIceFilter.isLocalLanHostCandidate(publicHost))
    }

    @Test
    fun encryptedLanSocket_authenticatesPeers_encryptsFrames_andRejectsBlockedPeer() = runBlocking {
        val keysA = LanCrypto.generateIdentityKeys()
        val keysB = LanCrypto.generateIdentityKeys()
        val profileA = LocalProfile(keysA.deviceId, keysA.instanceUuid, "Alex", "Pixel 8", AvatarColorPreset.SKY_INDIGO, keysA.publicKeyFingerprintHex)
        val profileB = LocalProfile(keysB.deviceId, keysB.instanceUuid, "Maya", "Studio Tab", AvatarColorPreset.EMERALD_TEAL, keysB.publicKeyFingerprintHex)

        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            val serverJob = async(Dispatchers.IO) {
                val raw = server.accept()
                EncryptedLanSocket.handshakeAsServer(
                    socket = raw,
                    localKeys = keysB,
                    localProfile = profileB,
                    localControlPort = server.localPort,
                    localFilePort = 0,
                    isPeerBlocked = { false }
                )
            }
            val clientJob = async(Dispatchers.IO) {
                val raw = Socket("127.0.0.1", server.localPort)
                EncryptedLanSocket.handshakeAsClient(
                    socket = raw,
                    localKeys = keysA,
                    localProfile = profileA,
                    localControlPort = 0,
                    localFilePort = 0,
                    isPeerBlocked = { false },
                    expectedPeerDeviceId = keysB.deviceId
                )
            }

            val serverSock = serverJob.await()
            val clientSock = clientJob.await()
            try {
                assertEquals(keysA.deviceId, serverSock.peer.deviceId)
                assertEquals(keysB.deviceId, clientSock.peer.deviceId)

                clientSock.writeFrame("Hello Offline LAN!".toByteArray())
                val receivedOnServer = serverSock.readFrame()!!.decodeToString()
                assertEquals("Hello Offline LAN!", receivedOnServer)

                serverSock.writeFrame("Ack Over AES-GCM!".toByteArray())
                val receivedOnClient = clientSock.readFrame()!!.decodeToString()
                assertEquals("Ack Over AES-GCM!", receivedOnClient)
            } finally {
                clientSock.close()
                serverSock.close()
            }

            // Now test blocked peer rejection during handshake
            val blockedServerJob = async(Dispatchers.IO) {
                val raw = server.accept()
                runCatching {
                    EncryptedLanSocket.handshakeAsServer(
                        socket = raw,
                        localKeys = keysB,
                        localProfile = profileB,
                        localControlPort = server.localPort,
                        localFilePort = 0,
                        isPeerBlocked = { id -> id == keysA.deviceId }
                    )
                }.exceptionOrNull()
            }
            val blockedClientJob = async(Dispatchers.IO) {
                val raw = Socket("127.0.0.1", server.localPort)
                runCatching {
                    EncryptedLanSocket.handshakeAsClient(
                        socket = raw,
                        localKeys = keysA,
                        localProfile = profileA,
                        localControlPort = 0,
                        localFilePort = 0,
                        isPeerBlocked = { false }
                    )
                }.exceptionOrNull()
            }

            val serverErr = blockedServerJob.await()
            val clientErr = blockedClientJob.await()
            assertTrue("Blocked peer must trigger LanSecurityException", serverErr is LanSecurityException)
            assertTrue("Client must fail when rejected by blocked policy", clientErr != null)
        }
    }

    @Test
    fun voiceNoteWaveformResampling_producesExactNormalizedBars() {
        val raw = listOf(0.1f, 0.4f, 0.9f, 0.2f, 0.8f)
        val bars = VoiceNoteEngine.resampleWaveform(raw, targetCount = 32)
        assertEquals(32, bars.size)
        assertTrue(bars.all { it in 0.1f..1.0f })
        assertTrue(VoiceNoteEngine.normalizeAmplitude(0) == 0.1f)
        assertTrue(VoiceNoteEngine.normalizeAmplitude(32767) == 1.0f)
    }

    @Test
    fun ipv4DisplayDeviceId_and_notificationPreferences_workCorrectly() {
        assertEquals("LN-C0A8-012A", LocalProfile.deriveDisplayIdFromIpv4("192.168.1.42"))
        assertEquals("LN-0A00-0001", LocalProfile.deriveDisplayIdFromIpv4("10.0.0.1"))
        assertEquals("LN-OFFLINE-0000", LocalProfile.deriveDisplayIdFromIpv4(null))

        val prefs = com.lanlink.domain.model.NotificationPreferences(masterEnabled = true, calls = true, others = false)
        assertTrue(prefs.isCategoryActive(com.lanlink.domain.model.NotificationCategory.CALLS))
        assertFalse(prefs.isCategoryActive(com.lanlink.domain.model.NotificationCategory.OTHERS))

        val mutedAll = prefs.copy(masterEnabled = false)
        assertFalse(mutedAll.isCategoryActive(com.lanlink.domain.model.NotificationCategory.CALLS))
    }
}
