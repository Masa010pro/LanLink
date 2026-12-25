package com.lanlink.domain.security

import com.lanlink.domain.model.DeviceIdentityKeys
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-offline LAN cryptographic primitives using BouncyCastle lightweight API + JCA AES-GCM.
 *
 * Security design:
 * 1. Device Identity: Persistent Ed25519 keypair + deterministic Device ID ("LN-XXXX-XXXX") derived
 *    from SHA-256(ed25519PublicKey). Prevents peer spoofing on open/shared Wi-Fi networks.
 * 2. Transport Key Agreement: Fresh ephemeral X25519 ECDH per TCP socket, authenticated by Ed25519
 *    signatures over the handshake transcript (ephemeral keys + random nonces + peer IDs).
 * 3. Payload Encryption: Directional 256-bit AES-GCM keys derived via HKDF-SHA256 with monotonic
 *    64-bit sequence counter nonces + direction tag, guaranteeing confidentiality, integrity, and
 *    replay protection for every control message and file chunk.
 */
object LanCrypto {
    private const val AES_GCM_TAG_BITS = 128
    private const val GCM_NONCE_BYTES = 12
    private const val AES_KEY_BYTES = 32
    private val secureRandom = SecureRandom()

    fun generateIdentityKeys(): DeviceIdentityKeys {
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(secureRandom))
        val kp = generator.generateKeyPair()
        val pub = (kp.public as Ed25519PublicKeyParameters).encoded
        val priv = (kp.private as Ed25519PrivateKeyParameters).encoded
        return fromKeyBytes(
            instanceUuid = UUID.randomUUID().toString(),
            ed25519PublicKey = pub,
            ed25519PrivateKey = priv
        )
    }

    fun fromKeyBytes(
        instanceUuid: String,
        ed25519PublicKey: ByteArray,
        ed25519PrivateKey: ByteArray
    ): DeviceIdentityKeys {
        require(ed25519PublicKey.size == 32) { "Ed25519 public key must be 32 bytes" }
        require(ed25519PrivateKey.size == 32) { "Ed25519 private key must be 32 bytes" }
        val fingerprintHex = sha256Hex(ed25519PublicKey)
        val deviceId = deriveShortDeviceId(ed25519PublicKey)
        return DeviceIdentityKeys(
            instanceUuid = instanceUuid,
            deviceId = deviceId,
            ed25519PublicKey = ed25519PublicKey.copyOf(),
            ed25519PrivateKey = ed25519PrivateKey.copyOf(),
            publicKeyFingerprintHex = fingerprintHex
        )
    }

    /**
     * Generates a deterministic short Device ID fingerprint matching the UI format "LN-84F2-A9C1".
     */
    fun deriveShortDeviceId(ed25519PublicKey: ByteArray): String {
        val hash = sha256(ed25519PublicKey)
        val part1 = "%02X%02X".format(hash[0], hash[1])
        val part2 = "%02X%02X".format(hash[2], hash[3])
        return "LN-$part1-$part2"
    }

    fun generateEphemeralX25519KeyPair(): Pair<ByteArray, ByteArray> {
        val generator = X25519KeyPairGenerator()
        generator.init(X25519KeyGenerationParameters(secureRandom))
        val kp = generator.generateKeyPair()
        val pub = (kp.public as X25519PublicKeyParameters).encoded
        val priv = (kp.private as X25519PrivateKeyParameters).encoded
        return pub to priv
    }

    fun computeX25519SharedSecret(localPrivateKey: ByteArray, remotePublicKey: ByteArray): ByteArray {
        val priv = X25519PrivateKeyParameters(localPrivateKey, 0)
        val pub = X25519PublicKeyParameters(remotePublicKey, 0)
        val secret = ByteArray(32)
        priv.generateSecret(pub, secret, 0)
        return secret
    }

    fun signEd25519(privateKey: ByteArray, message: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKey, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun verifyEd25519(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        return try {
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            verifier.update(message, 0, message.size)
            verifier.verifySignature(signature)
        } catch (_: Exception) {
            false
        }
    }

    data class SessionCipherKeys(
        val clientToServerKey: ByteArray,
        val serverToClientKey: ByteArray
    )

    /**
     * Derives independent 256-bit AES-GCM keys for client->server and server->client traffic.
     */
    fun deriveSessionKeys(
        sharedSecret: ByteArray,
        transcriptHash: ByteArray
    ): SessionCipherKeys {
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        val info = "LanLink-LAN-v1-SessionKeys".toByteArray(Charsets.UTF_8)
        hkdf.init(HKDFParameters(sharedSecret, transcriptHash, info))
        val keyMaterial = ByteArray(AES_KEY_BYTES * 2)
        hkdf.generateBytes(keyMaterial, 0, keyMaterial.size)
        return SessionCipherKeys(
            clientToServerKey = keyMaterial.copyOfRange(0, AES_KEY_BYTES),
            serverToClientKey = keyMaterial.copyOfRange(AES_KEY_BYTES, AES_KEY_BYTES * 2)
        )
    }

    /**
     * Deterministic 96-bit GCM nonce = 4-byte direction prefix + 8-byte monotonic sequence number.
     */
    fun buildNonce(directionTag: Int, sequenceNumber: Long): ByteArray {
        return ByteBuffer.allocate(GCM_NONCE_BYTES)
            .putInt(directionTag)
            .putLong(sequenceNumber)
            .array()
    }

    fun encryptAesGcm(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        associatedData: ByteArray? = null
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(AES_GCM_TAG_BITS, nonce)
        )
        if (associatedData != null && associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        return cipher.doFinal(plaintext)
    }

    fun decryptAesGcm(
        key: ByteArray,
        nonce: ByteArray,
        ciphertext: ByteArray,
        associatedData: ByteArray? = null
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(AES_GCM_TAG_BITS, nonce)
        )
        if (associatedData != null && associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        return cipher.doFinal(ciphertext)
    }

    fun randomBytes(length: Int): ByteArray = ByteArray(length).also { secureRandom.nextBytes(it) }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun sha256Hex(data: ByteArray): String = sha256(data).toHexString()

    fun sha256Hex(inputStream: InputStream, bufferSize: Int = 64 * 1024): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(bufferSize)
        var read: Int
        while (inputStream.read(buffer).also { read = it } != -1) {
            digest.update(buffer, 0, read)
        }
        return digest.digest().toHexString()
    }

    fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decodeBase64(encoded: String): ByteArray = Base64.getDecoder().decode(encoded)

    fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
}

/**
 * Enforces the 100% offline LAN-only invariant on all socket addresses and ICE candidates.
 * Strictly permits only private RFC 1918 subnets (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16)
 * and IPv4 link-local (169.254.0.0/16). Loopback (127.0.0.0/8) is disabled in production and
 * enabled only when explicitly opted in for unit testing.
 */
object LanAddressValidator {
    fun isAllowedLanIpv4(address: String, allowLoopbackForTests: Boolean = false): Boolean {
        val trimmed = address.trim()
        val parts = trimmed.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false

        val (a, b, _, _) = octets
        val isRfc1918 = (a == 10) ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168)
        val isLinkLocal = (a == 169 && b == 254)
        val isLoopback = (a == 127)

        return isRfc1918 || isLinkLocal || (allowLoopbackForTests && isLoopback)
    }

    fun isAllowedLanAddress(inetAddress: InetAddress, allowLoopbackForTests: Boolean = false): Boolean {
        if (inetAddress !is Inet4Address) return false
        return isAllowedLanIpv4(inetAddress.hostAddress ?: return false, allowLoopbackForTests)
    }
}
