package mihon.data.grammar

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import logcat.LogPriority
import mihon.domain.grammar.model.AiProvider
import mihon.domain.grammar.service.SecretStore
import tachiyomi.core.common.util.system.logcat
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidKeystoreSecretStore(
    context: Context,
) : SecretStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun getApiKey(provider: AiProvider): String {
        val prefKey = prefKeyFor(provider)
        val encoded = prefs.getString(prefKey, null) ?: return ""
        return try {
            decrypt(encoded)
        } catch (e: GeneralSecurityException) {
            logcat(LogPriority.WARN, e) {
                "Failed to decrypt stored API key for $provider; clearing corrupted entry"
            }
            prefs.edit()
                .remove(prefKey)
                .putBoolean(invalidationKeyFor(provider), true)
                .apply()
            ""
        } catch (e: IllegalArgumentException) {
            logcat(LogPriority.WARN, e) {
                "Malformed encrypted API key entry for $provider; clearing entry"
            }
            prefs.edit()
                .remove(prefKey)
                .putBoolean(invalidationKeyFor(provider), true)
                .apply()
            ""
        }
    }

    @Synchronized
    override fun setApiKey(provider: AiProvider, apiKey: String) {
        val trimmed = apiKey.trim()
        val prefKey = prefKeyFor(provider)
        val invalidationKey = invalidationKeyFor(provider)
        if (trimmed.isEmpty()) {
            prefs.edit()
                .remove(prefKey)
                .remove(invalidationKey)
                .apply()
            return
        }

        val encrypted = encrypt(trimmed)
        prefs.edit()
            .putString(prefKey, encrypted)
            .remove(invalidationKey)
            .apply()
    }

    @Synchronized
    override fun hasApiKey(provider: AiProvider): Boolean {
        return getApiKey(provider).isNotBlank()
    }

    @Synchronized
    override fun consumeInvalidationNotice(provider: AiProvider): Boolean {
        val key = invalidationKeyFor(provider)
        val wasInvalidated = prefs.getBoolean(key, false)
        if (wasInvalidated) {
            prefs.edit().remove(key).apply()
        }
        return wasInvalidated
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(encoded: String): String {
        val parts = encoded.split(':', limit = 2)
        if (parts.size != 2) throw IllegalArgumentException("Invalid encrypted secret format")
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val key = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw GeneralSecurityException("Keystore entry missing")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun prefKeyFor(provider: AiProvider): String = when (provider) {
        AiProvider.GEMINI -> "gemini_api_key"
        AiProvider.OPENAI_COMPATIBLE -> "openai_api_key"
    }

    private fun invalidationKeyFor(provider: AiProvider): String = when (provider) {
        AiProvider.GEMINI -> "invalidated_gemini"
        AiProvider.OPENAI_COMPATIBLE -> "invalidated_openai"
    }

    companion object {
        private const val PREFS_NAME = "jl_secure_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "jl_ai_api_key_master"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val GCM_TAG_BITS = 128
    }
}
