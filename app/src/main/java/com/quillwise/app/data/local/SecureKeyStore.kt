package com.quillwise.app.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

import com.quillwise.app.data.ai.AiProviderType

interface ApiKeyStore {
    fun getApiKey(): String?
    fun setApiKey(key: String)
    fun clearApiKey()

    fun getApiKey(provider: AiProviderType): String? =
        if (provider == AiProviderType.GEMINI) getApiKey() else null

    fun setApiKey(provider: AiProviderType, key: String) {
        if (provider == AiProviderType.GEMINI) setApiKey(key)
    }

    fun clearApiKey(provider: AiProviderType) {
        if (provider == AiProviderType.GEMINI) clearApiKey()
    }

    fun configuredProviders(): Set<AiProviderType> =
        AiProviderType.entries.filterTo(mutableSetOf()) { !getApiKey(it).isNullOrBlank() }
}

/**
 * Pure JVM-testable AES-256-GCM cipher helper storing [12-byte IV || ciphertext+tag].
 */
object AesGcmCipher {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128

    fun encrypt(plaintext: String, secretKey: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return ByteArray(iv.size + ciphertext.size).also { out ->
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ciphertext, 0, out, iv.size, ciphertext.size)
        }
    }

    fun decrypt(payload: ByteArray, secretKey: SecretKey): String? {
        if (payload.size <= IV_LENGTH_BYTES) return null
        return runCatching {
            val iv = payload.copyOfRange(0, IV_LENGTH_BYTES)
            val ciphertext = payload.copyOfRange(IV_LENGTH_BYTES, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrNull()
    }
}

/**
 * Encrypts the user's Gemini API key with a hardware-backed (when available)
 * Android Keystore AES-256-GCM key. Never logs or backs up the stored value.
 */
class SecureKeyStore(context: Context) : ApiKeyStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getApiKey(): String? = getApiKey(AiProviderType.GEMINI)

    override fun setApiKey(key: String) = setApiKey(AiProviderType.GEMINI, key)

    override fun clearApiKey() = clearApiKey(AiProviderType.GEMINI)

    override fun getApiKey(provider: AiProviderType): String? {
        val encoded = prefs.getString(prefKeyFor(provider), null) ?: return null
        val bytes = runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull() ?: return null
        val secretKey = getOrCreateSecretKey() ?: return null
        return AesGcmCipher.decrypt(bytes, secretKey)?.takeIf { it.isNotBlank() }
    }

    override fun setApiKey(provider: AiProviderType, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            clearApiKey(provider)
            return
        }
        val secretKey = getOrCreateSecretKey() ?: return
        val encrypted = AesGcmCipher.encrypt(trimmed, secretKey)
        val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit().putString(prefKeyFor(provider), encoded).apply()
    }

    override fun clearApiKey(provider: AiProviderType) {
        prefs.edit().remove(prefKeyFor(provider)).apply()
    }

    private fun prefKeyFor(provider: AiProviderType): String = when (provider) {
        AiProviderType.GEMINI -> KEY_CIPHERTEXT
        else -> "api_key_enc_${provider.name.lowercase()}"
    }

    private fun getOrCreateSecretKey(): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        generator.generateKey()
    }.getOrNull()

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "quillwise_gemini_key_v1"
        private const val PREFS_NAME = "quillwise_secure_prefs"
        private const val KEY_CIPHERTEXT = "gemini_api_key_enc"
    }
}
