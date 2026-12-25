package com.lanlink.network.security

import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.DeviceIdentityKeys
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.security.LanCrypto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class HandshakeMessage(
    val version: Int = 1,
    val deviceId: String,
    val ed25519PubB64: String,
    val ephemeralX25519PubB64: String,
    val nonceB64: String,
    val displayName: String,
    val deviceTag: String,
    val avatarColor: AvatarColorPreset,
    val controlPort: Int,
    val filePort: Int,
    val signatureB64: String
)

data class AuthenticatedPeerInfo(
    val deviceId: String,
    val ed25519PublicKeyBase64: String,
    val publicKeyFingerprintHex: String,
    val displayName: String,
    val deviceTag: String,
    val avatarColor: AvatarColorPreset,
    val controlPort: Int,
    val filePort: Int,
    val remoteIpAddress: String
)

class LanSecurityException(message: String) : IOException(message)

/**
 * Authenticated, end-to-end encrypted LAN TCP socket wrapper.
 *
 * Handshake guarantees:
 * 1. Both peers prove ownership of their Ed25519 identity key (which deterministically derives their Device ID).
 * 2. Both peers perform ephemeral X25519 ECDH for forward secrecy on every connection.
 * 3. Trust/Block policy is checked BEFORE accepting payloads; BLOCKED peers are terminated immediately.
 * 4. Every subsequent frame is authenticated and encrypted with AES-256-GCM + monotonic sequence nonces.
 */
class EncryptedLanSocket private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    val peer: AuthenticatedPeerInfo,
    private val sendKey: ByteArray,
    private val receiveKey: ByteArray,
    private val sendDirectionTag: Int,
    private val receiveDirectionTag: Int
) : Closeable {

    private val sendSeq = AtomicLong(0L)
    private val recvSeq = AtomicLong(0L)
    private val writeMutex = Mutex()
    private val readMutex = Mutex()
    private val closed = AtomicBoolean(false)

    val isOpen: Boolean
        get() = !closed.get() && !socket.isClosed && socket.isConnected

    suspend fun writeFrame(plaintext: ByteArray) = writeMutex.withLock {
        if (closed.get()) throw IOException("EncryptedLanSocket is closed")
        if (plaintext.size > MAX_FRAME_BYTES) {
            throw IOException("Frame exceeds maximum size: ${plaintext.size}")
        }
        val seq = sendSeq.getAndIncrement()
        val nonce = LanCrypto.buildNonce(sendDirectionTag, seq)
        val aad = ByteBuffer.allocate(8).putLong(seq).array()
        val ciphertext = LanCrypto.encryptAesGcm(sendKey, nonce, plaintext, aad)
        output.writeInt(ciphertext.size)
        output.write(ciphertext)
        output.flush()
    }

    /**
     * Reads and decrypts the next frame, returning null cleanly on EOF.
     */
    suspend fun readFrame(): ByteArray? = readMutex.withLock {
        if (closed.get()) return null
        val frameLength = try {
            input.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (frameLength <= 0 || frameLength > MAX_FRAME_BYTES + 64) {
            throw LanSecurityException("Invalid encrypted frame length: $frameLength")
        }
        val ciphertext = ByteArray(frameLength)
        input.readFully(ciphertext)
        val seq = recvSeq.getAndIncrement()
        val nonce = LanCrypto.buildNonce(receiveDirectionTag, seq)
        val aad = ByteBuffer.allocate(8).putLong(seq).array()
        return try {
            LanCrypto.decryptAesGcm(receiveKey, nonce, ciphertext, aad)
        } catch (e: Exception) {
            throw LanSecurityException("AES-GCM authentication failed (seq=$seq): ${e.message}")
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { input.close() }
            runCatching { output.close() }
            runCatching { socket.close() }
            sendKey.fill(0)
            receiveKey.fill(0)
        }
    }

    companion object {
        private const val DIR_CLIENT_TO_SERVER = 0x43325301
        private const val DIR_SERVER_TO_CLIENT = 0x53324302
        private const val MAX_HANDSHAKE_BYTES = 16 * 1024
        private const val MAX_FRAME_BYTES = 2 * 1024 * 1024 // 2 MB max single encrypted frame
        private const val HANDSHAKE_TIMEOUT_MS = 8_000
        private val json = Json { ignoreUnknownKeys = true }

        suspend fun handshakeAsClient(
            socket: Socket,
            localKeys: DeviceIdentityKeys,
            localProfile: LocalProfile,
            localControlPort: Int,
            localFilePort: Int,
            isPeerBlocked: suspend (deviceId: String) -> Boolean,
            expectedPeerDeviceId: String? = null
        ): EncryptedLanSocket {
            val previousTimeout = socket.soTimeout
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

            try {
                val (clientEphPub, clientEphPriv) = LanCrypto.generateEphemeralX25519KeyPair()
                val clientNonce = LanCrypto.randomBytes(16)
                val clientHello = createSignedHandshake(
                    keys = localKeys,
                    profile = localProfile,
                    ephemeralPub = clientEphPub,
                    nonce = clientNonce,
                    controlPort = localControlPort,
                    filePort = localFilePort,
                    peerNonceForBinding = null
                )
                writePlainHandshake(output, clientHello)

                val serverHello = readPlainHandshake(input)
                val serverPeer = verifyHandshake(
                    msg = serverHello,
                    expectedPeerNonce = clientNonce,
                    remoteIp = socket.inetAddress?.hostAddress.orEmpty()
                )
                if (expectedPeerDeviceId != null && serverPeer.deviceId != expectedPeerDeviceId) {
                    throw LanSecurityException("Peer identity mismatch: expected $expectedPeerDeviceId, got ${serverPeer.deviceId}")
                }
                if (isPeerBlocked(serverPeer.deviceId)) {
                    throw LanSecurityException("Connection rejected: peer ${serverPeer.deviceId} is BLOCKED")
                }

                val sharedSecret = LanCrypto.computeX25519SharedSecret(
                    clientEphPriv,
                    LanCrypto.decodeBase64(serverHello.ephemeralX25519PubB64)
                )
                val transcriptHash = computeTranscriptHash(clientHello, serverHello)
                val keys = LanCrypto.deriveSessionKeys(sharedSecret, transcriptHash)
                clientEphPriv.fill(0)
                sharedSecret.fill(0)
                socket.soTimeout = previousTimeout

                return EncryptedLanSocket(
                    socket = socket,
                    input = input,
                    output = output,
                    peer = serverPeer,
                    sendKey = keys.clientToServerKey,
                    receiveKey = keys.serverToClientKey,
                    sendDirectionTag = DIR_CLIENT_TO_SERVER,
                    receiveDirectionTag = DIR_SERVER_TO_CLIENT
                )
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }

        suspend fun handshakeAsServer(
            socket: Socket,
            localKeys: DeviceIdentityKeys,
            localProfile: LocalProfile,
            localControlPort: Int,
            localFilePort: Int,
            isPeerBlocked: suspend (deviceId: String) -> Boolean
        ): EncryptedLanSocket {
            val previousTimeout = socket.soTimeout
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

            try {
                val clientHello = readPlainHandshake(input)
                val clientPeer = verifyHandshake(
                    msg = clientHello,
                    expectedPeerNonce = null,
                    remoteIp = socket.inetAddress?.hostAddress.orEmpty()
                )
                if (isPeerBlocked(clientPeer.deviceId)) {
                    throw LanSecurityException("Incoming connection rejected: peer ${clientPeer.deviceId} is BLOCKED")
                }

                val (serverEphPub, serverEphPriv) = LanCrypto.generateEphemeralX25519KeyPair()
                val serverNonce = LanCrypto.randomBytes(16)
                val clientNonce = LanCrypto.decodeBase64(clientHello.nonceB64)
                val serverHello = createSignedHandshake(
                    keys = localKeys,
                    profile = localProfile,
                    ephemeralPub = serverEphPub,
                    nonce = serverNonce,
                    controlPort = localControlPort,
                    filePort = localFilePort,
                    peerNonceForBinding = clientNonce
                )
                writePlainHandshake(output, serverHello)

                val sharedSecret = LanCrypto.computeX25519SharedSecret(
                    serverEphPriv,
                    LanCrypto.decodeBase64(clientHello.ephemeralX25519PubB64)
                )
                val transcriptHash = computeTranscriptHash(clientHello, serverHello)
                val keys = LanCrypto.deriveSessionKeys(sharedSecret, transcriptHash)
                serverEphPriv.fill(0)
                sharedSecret.fill(0)
                socket.soTimeout = previousTimeout

                return EncryptedLanSocket(
                    socket = socket,
                    input = input,
                    output = output,
                    peer = clientPeer,
                    sendKey = keys.serverToClientKey,
                    receiveKey = keys.clientToServerKey,
                    sendDirectionTag = DIR_SERVER_TO_CLIENT,
                    receiveDirectionTag = DIR_CLIENT_TO_SERVER
                )
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }

        private fun createSignedHandshake(
            keys: DeviceIdentityKeys,
            profile: LocalProfile,
            ephemeralPub: ByteArray,
            nonce: ByteArray,
            controlPort: Int,
            filePort: Int,
            peerNonceForBinding: ByteArray?
        ): HandshakeMessage {
            val edPubB64 = LanCrypto.encodeBase64(keys.ed25519PublicKey)
            val ephPubB64 = LanCrypto.encodeBase64(ephemeralPub)
            val nonceB64 = LanCrypto.encodeBase64(nonce)
            val signingData = buildSignatureInput(
                deviceId = keys.deviceId,
                edPubB64 = edPubB64,
                ephPubB64 = ephPubB64,
                nonceB64 = nonceB64,
                peerNonce = peerNonceForBinding
            )
            val signature = LanCrypto.signEd25519(keys.ed25519PrivateKey, signingData)
            return HandshakeMessage(
                deviceId = keys.deviceId,
                ed25519PubB64 = edPubB64,
                ephemeralX25519PubB64 = ephPubB64,
                nonceB64 = nonceB64,
                displayName = profile.displayName.ifBlank { keys.deviceId },
                deviceTag = profile.deviceTag,
                avatarColor = profile.avatarColor,
                controlPort = controlPort,
                filePort = filePort,
                signatureB64 = LanCrypto.encodeBase64(signature)
            )
        }

        private fun verifyHandshake(
            msg: HandshakeMessage,
            expectedPeerNonce: ByteArray?,
            remoteIp: String
        ): AuthenticatedPeerInfo {
            val edPub = LanCrypto.decodeBase64(msg.ed25519PubB64)
            val ephPub = LanCrypto.decodeBase64(msg.ephemeralX25519PubB64)
            val sig = LanCrypto.decodeBase64(msg.signatureB64)
            if (edPub.size != 32 || ephPub.size != 32 || sig.size != 64) {
                throw LanSecurityException("Malformed handshake key material")
            }
            val derivedId = LanCrypto.deriveShortDeviceId(edPub)
            if (derivedId != msg.deviceId) {
                throw LanSecurityException("Spoofed Device ID: claimed ${msg.deviceId}, derived $derivedId")
            }
            val signingData = buildSignatureInput(
                deviceId = msg.deviceId,
                edPubB64 = msg.ed25519PubB64,
                ephPubB64 = msg.ephemeralX25519PubB64,
                nonceB64 = msg.nonceB64,
                peerNonce = expectedPeerNonce
            )
            if (!LanCrypto.verifyEd25519(edPub, signingData, sig)) {
                throw LanSecurityException("Invalid Ed25519 handshake signature from ${msg.deviceId}")
            }
            return AuthenticatedPeerInfo(
                deviceId = msg.deviceId,
                ed25519PublicKeyBase64 = msg.ed25519PubB64,
                publicKeyFingerprintHex = LanCrypto.sha256Hex(edPub),
                displayName = msg.displayName,
                deviceTag = msg.deviceTag,
                avatarColor = msg.avatarColor,
                controlPort = msg.controlPort,
                filePort = msg.filePort,
                remoteIpAddress = remoteIp
            )
        }

        private fun buildSignatureInput(
            deviceId: String,
            edPubB64: String,
            ephPubB64: String,
            nonceB64: String,
            peerNonce: ByteArray?
        ): ByteArray {
            val peerNonceB64 = peerNonce?.let { LanCrypto.encodeBase64(it) }.orEmpty()
            return "LanLink-HS-v1|$deviceId|$edPubB64|$ephPubB64|$nonceB64|$peerNonceB64"
                .toByteArray(Charsets.UTF_8)
        }

        private fun computeTranscriptHash(clientHello: HandshakeMessage, serverHello: HandshakeMessage): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(clientHello.deviceId.toByteArray(Charsets.UTF_8))
            md.update(LanCrypto.decodeBase64(clientHello.ephemeralX25519PubB64))
            md.update(LanCrypto.decodeBase64(clientHello.nonceB64))
            md.update(serverHello.deviceId.toByteArray(Charsets.UTF_8))
            md.update(LanCrypto.decodeBase64(serverHello.ephemeralX25519PubB64))
            md.update(LanCrypto.decodeBase64(serverHello.nonceB64))
            return md.digest()
        }

        private fun writePlainHandshake(output: DataOutputStream, msg: HandshakeMessage) {
            val bytes = json.encodeToString(msg).toByteArray(Charsets.UTF_8)
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }

        private fun readPlainHandshake(input: DataInputStream): HandshakeMessage {
            val size = input.readInt()
            if (size <= 0 || size > MAX_HANDSHAKE_BYTES) {
                throw LanSecurityException("Invalid handshake frame size: $size")
            }
            val bytes = ByteArray(size)
            input.readFully(bytes)
            return json.decodeFromString(bytes.decodeToString())
        }
    }
}
