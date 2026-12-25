package com.lanlink.data.local.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallAudioQuality
import com.lanlink.domain.model.CallVideoQuality
import com.lanlink.domain.model.DeviceIdentityKeys
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.NotificationCategory
import com.lanlink.domain.model.NotificationPreferences
import com.lanlink.domain.model.ThemeMode
import com.lanlink.domain.security.LanCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.lanLinkDataStore: DataStore<Preferences> by preferencesDataStore(name = "lanlink_identity_prefs")

/**
 * Encrypts the Ed25519 private key at rest using an Android Keystore hardware-backed AES-256-GCM key.
 */
internal object LocalKeyProtector {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "lanlink_ed25519_wrap_key_v1"
    private const val GCM_TAG_BITS = 128

    fun wrap(plaintext: ByteArray): String {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return "${LanCrypto.encodeBase64(iv)}:${LanCrypto.encodeBase64(ciphertext)}"
    }

    fun unwrap(wrapped: String): ByteArray {
        val parts = wrapped.split(':')
        require(parts.size == 2) { "Corrupted wrapped identity key" }
        val iv = LanCrypto.decodeBase64(parts[0])
        val ciphertext = LanCrypto.decodeBase64(parts[1])
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

/**
 * Persists the local device's one-time cryptographic identity, uploaded photo paths,
 * and all Account & App settings in Jetpack DataStore.
 */
class IdentityDataStore(private val context: Context) {
    private val keyInitMutex = Mutex()

    private object Keys {
        val INSTANCE_UUID = stringPreferencesKey("instance_uuid")
        val ED25519_PUB_B64 = stringPreferencesKey("ed25519_pub_b64")
        val ED25519_PRIV_WRAPPED = stringPreferencesKey("ed25519_priv_wrapped")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val DEVICE_TAG = stringPreferencesKey("device_tag")
        val AVATAR_COLOR = stringPreferencesKey("avatar_color")
        val AVATAR_PHOTO_PATH = stringPreferencesKey("avatar_photo_path")
        val IS_DISCOVERABLE = booleanPreferencesKey("is_discoverable")
        val AUTO_ACCEPT_TRUSTED_FILES = booleanPreferencesKey("auto_accept_trusted_files")
        val AUTO_ACCEPT_TRUSTED_CALLS = booleanPreferencesKey("auto_accept_trusted_calls")
        val READ_RECEIPTS = booleanPreferencesKey("read_receipts")

        // App Settings
        val NOTIF_MASTER = booleanPreferencesKey("notif_master")
        val NOTIF_CALLS = booleanPreferencesKey("notif_calls")
        val NOTIF_MESSAGES = booleanPreferencesKey("notif_messages")
        val NOTIF_IMAGES = booleanPreferencesKey("notif_images")
        val NOTIF_MEDIA = booleanPreferencesKey("notif_media")
        val NOTIF_FILES = booleanPreferencesKey("notif_files")
        val NOTIF_OTHERS = booleanPreferencesKey("notif_others")

        val AUDIO_CALL_BG_PATH = stringPreferencesKey("audio_call_bg_path")
        val VIDEO_CALL_BG_PATH = stringPreferencesKey("video_call_bg_path")

        val KEEP_IN_BACKGROUND = booleanPreferencesKey("keep_in_background")
        val AUTO_SCAN = booleanPreferencesKey("auto_scan")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val SAVE_TO_GALLERY = booleanPreferencesKey("save_to_gallery")
        val SAVE_TO_FILES = booleanPreferencesKey("save_to_files")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val IS_ONBOARDED = booleanPreferencesKey("is_onboarded")
    }

    suspend fun getOrCreateIdentityKeys(): DeviceIdentityKeys = keyInitMutex.withLock {
        val prefs = context.lanLinkDataStore.data.first()
        val existingUuid = prefs[Keys.INSTANCE_UUID]
        val existingPub = prefs[Keys.ED25519_PUB_B64]
        val existingPrivWrapped = prefs[Keys.ED25519_PRIV_WRAPPED]

        if (existingUuid != null && existingPub != null && existingPrivWrapped != null) {
            val pubBytes = LanCrypto.decodeBase64(existingPub)
            val privBytes = LocalKeyProtector.unwrap(existingPrivWrapped)
            return LanCrypto.fromKeyBytes(existingUuid, pubBytes, privBytes)
        }

        val generated = LanCrypto.generateIdentityKeys()
        val wrappedPriv = LocalKeyProtector.wrap(generated.ed25519PrivateKey)
        context.lanLinkDataStore.edit { edit ->
            edit[Keys.INSTANCE_UUID] = generated.instanceUuid
            edit[Keys.ED25519_PUB_B64] = LanCrypto.encodeBase64(generated.ed25519PublicKey)
            edit[Keys.ED25519_PRIV_WRAPPED] = wrappedPriv
            if (edit[Keys.IS_DISCOVERABLE] == null) edit[Keys.IS_DISCOVERABLE] = true
            if (edit[Keys.AUTO_ACCEPT_TRUSTED_FILES] == null) edit[Keys.AUTO_ACCEPT_TRUSTED_FILES] = true
            if (edit[Keys.AUTO_ACCEPT_TRUSTED_CALLS] == null) edit[Keys.AUTO_ACCEPT_TRUSTED_CALLS] = false
            if (edit[Keys.READ_RECEIPTS] == null) edit[Keys.READ_RECEIPTS] = true
            if (edit[Keys.KEEP_IN_BACKGROUND] == null) edit[Keys.KEEP_IN_BACKGROUND] = true
            if (edit[Keys.AUTO_SCAN] == null) edit[Keys.AUTO_SCAN] = true
        }
        generated
    }

    fun observeProfile(keys: DeviceIdentityKeys): Flow<LocalProfile> {
        return context.lanLinkDataStore.data.map { prefs ->
            val avatarPreset = prefs[Keys.AVATAR_COLOR]
                ?.let { runCatching { AvatarColorPreset.valueOf(it) }.getOrNull() }
                ?: AvatarColorPreset.SKY_INDIGO
            val videoQuality = prefs[Keys.VIDEO_QUALITY]
                ?.let { runCatching { CallVideoQuality.valueOf(it) }.getOrNull() }
                ?: CallVideoQuality.HIGHEST
            val audioQuality = prefs[Keys.AUDIO_QUALITY]
                ?.let { runCatching { CallAudioQuality.valueOf(it) }.getOrNull() }
                ?: CallAudioQuality.HIGHEST
            val themeMode = prefs[Keys.THEME_MODE]
                ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM

            LocalProfile(
                deviceId = keys.deviceId,
                instanceUuid = keys.instanceUuid,
                displayName = prefs[Keys.DISPLAY_NAME] ?: "",
                deviceTag = prefs[Keys.DEVICE_TAG] ?: android.os.Build.MODEL.orEmpty(),
                avatarColor = avatarPreset,
                publicKeyFingerprintHex = keys.publicKeyFingerprintHex,
                avatarPhotoPath = prefs[Keys.AVATAR_PHOTO_PATH]?.takeIf { it.isNotBlank() },
                isDiscoverable = prefs[Keys.IS_DISCOVERABLE] ?: true,
                autoAcceptTrustedFiles = prefs[Keys.AUTO_ACCEPT_TRUSTED_FILES] ?: true,
                autoAcceptTrustedCalls = prefs[Keys.AUTO_ACCEPT_TRUSTED_CALLS] ?: false,
                readReceiptsEnabled = prefs[Keys.READ_RECEIPTS] ?: true,
                notifications = NotificationPreferences(
                    masterEnabled = prefs[Keys.NOTIF_MASTER] ?: true,
                    calls = prefs[Keys.NOTIF_CALLS] ?: true,
                    messages = prefs[Keys.NOTIF_MESSAGES] ?: true,
                    images = prefs[Keys.NOTIF_IMAGES] ?: true,
                    media = prefs[Keys.NOTIF_MEDIA] ?: true,
                    files = prefs[Keys.NOTIF_FILES] ?: true,
                    others = prefs[Keys.NOTIF_OTHERS] ?: false
                ),
                audioCallBgPath = prefs[Keys.AUDIO_CALL_BG_PATH]?.takeIf { it.isNotBlank() },
                videoCallBgPath = prefs[Keys.VIDEO_CALL_BG_PATH]?.takeIf { it.isNotBlank() },
                keepInBackground = prefs[Keys.KEEP_IN_BACKGROUND] ?: true,
                autoScan = prefs[Keys.AUTO_SCAN] ?: true,
                videoQuality = videoQuality,
                audioQuality = audioQuality,
                saveToGallery = prefs[Keys.SAVE_TO_GALLERY] ?: false,
                saveToFiles = prefs[Keys.SAVE_TO_FILES] ?: false,
                themeMode = themeMode,
                isOnboarded = prefs[Keys.IS_ONBOARDED] ?: false
            )
        }
    }

    suspend fun saveProfile(
        displayName: String,
        deviceTag: String,
        avatarColor: AvatarColorPreset,
        markOnboarded: Boolean
    ) {
        val cleanName = displayName.trim().take(LocalProfile.MAX_DISPLAY_NAME_LENGTH)
        val cleanTag = deviceTag.trim().take(LocalProfile.MAX_DEVICE_TAG_LENGTH)
        context.lanLinkDataStore.edit { edit ->
            edit[Keys.DISPLAY_NAME] = cleanName
            if (cleanTag.isNotEmpty()) edit[Keys.DEVICE_TAG] = cleanTag
            edit[Keys.AVATAR_COLOR] = avatarColor.name
            if (markOnboarded) edit[Keys.IS_ONBOARDED] = true
        }
    }

    suspend fun setAvatarPhotoPath(path: String?) {
        context.lanLinkDataStore.edit { edit ->
            if (path.isNullOrBlank()) edit.remove(Keys.AVATAR_PHOTO_PATH)
            else edit[Keys.AVATAR_PHOTO_PATH] = path
        }
    }

    suspend fun setDiscoverable(discoverable: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.IS_DISCOVERABLE] = discoverable }
    }

    suspend fun setAutoAcceptTrustedFiles(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.AUTO_ACCEPT_TRUSTED_FILES] = enabled }
    }

    suspend fun setAutoAcceptTrustedCalls(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.AUTO_ACCEPT_TRUSTED_CALLS] = enabled }
    }

    suspend fun setReadReceipts(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.READ_RECEIPTS] = enabled }
    }

    suspend fun setNotificationsMaster(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.NOTIF_MASTER] = enabled }
    }

    suspend fun setNotificationCategory(category: NotificationCategory, enabled: Boolean) {
        context.lanLinkDataStore.edit { edit ->
            if (enabled) edit[Keys.NOTIF_MASTER] = true
            when (category) {
                NotificationCategory.CALLS -> edit[Keys.NOTIF_CALLS] = enabled
                NotificationCategory.MESSAGES -> edit[Keys.NOTIF_MESSAGES] = enabled
                NotificationCategory.IMAGES -> edit[Keys.NOTIF_IMAGES] = enabled
                NotificationCategory.MEDIA -> edit[Keys.NOTIF_MEDIA] = enabled
                NotificationCategory.FILES -> edit[Keys.NOTIF_FILES] = enabled
                NotificationCategory.OTHERS -> edit[Keys.NOTIF_OTHERS] = enabled
            }
        }
    }

    suspend fun setCallBackgroundPath(isVideo: Boolean, path: String?) {
        val key = if (isVideo) Keys.VIDEO_CALL_BG_PATH else Keys.AUDIO_CALL_BG_PATH
        context.lanLinkDataStore.edit { edit ->
            if (path.isNullOrBlank()) edit.remove(key)
            else edit[key] = path
        }
    }

    suspend fun setKeepInBackground(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.KEEP_IN_BACKGROUND] = enabled }
    }

    suspend fun setAutoScan(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.AUTO_SCAN] = enabled }
    }

    suspend fun setVideoQuality(quality: CallVideoQuality) {
        context.lanLinkDataStore.edit { it[Keys.VIDEO_QUALITY] = quality.name }
    }

    suspend fun setAudioQuality(quality: CallAudioQuality) {
        context.lanLinkDataStore.edit { it[Keys.AUDIO_QUALITY] = quality.name }
    }

    suspend fun setSaveToGallery(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.SAVE_TO_GALLERY] = enabled }
    }

    suspend fun setSaveToFiles(enabled: Boolean) {
        context.lanLinkDataStore.edit { it[Keys.SAVE_TO_FILES] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.lanLinkDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }
}
