package com.olchat.app.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Secret storage abstraction. Only the Keystore-backed implementation is used in the app; tests can fake it. */
interface SecretStore {
    fun put(key: String, value: String)
    fun get(key: String): String?
    fun remove(key: String)
}

/**
 * API keys and tokens live ONLY here: AES-256-GCM encrypted values in a private SharedPreferences file whose
 * key never leaves the Android Keystore. The file is excluded from Auto Backup, the folder mirror, exports and sync.
 */
@Singleton
class KeystoreSecretStore @Inject constructor(@ApplicationContext private val context: Context) : SecretStore {

    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /**
     * Writes are committed synchronously: a secret must be on disk before the call returns, even if the app is
     * swiped away or force-stopped right after saving. All Keystore access is serialised, so two concurrent
     * first-time saves cannot generate competing master keys (which would make earlier values undecryptable).
     */
    override fun put(key: String, value: String) {
        synchronized(lock) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val encoded = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)
            if (!prefs.edit().putString(key, encoded).commit()) Log.w(TAG, "Could not persist secret '$key'")
        }
    }

    override fun get(key: String): String? = synchronized(lock) {
        val stored = prefs.getString(key, null) ?: return null
        try {
            val sep = stored.indexOf(':')
            if (sep <= 0) return null
            val iv = Base64.decode(stored.substring(0, sep), Base64.NO_WRAP)
            val data = Base64.decode(stored.substring(sep + 1), Base64.NO_WRAP)
            // Never generate a key while reading: if the master key is gone the value cannot be recovered.
            val master = existingSecretKey() ?: run { Log.w(TAG, "Master key missing; secret '$key' cannot be read"); return null }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Could not decrypt secret '$key'", e)
            null
        }
    }

    override fun remove(key: String) {
        synchronized(lock) { prefs.edit().remove(key).commit() }
    }

    private fun existingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return keyStore.getKey(ALIAS, null) as? SecretKey
    }

    private fun secretKey(): SecretKey {
        existingSecretKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        const val PREFS = "olchat_secrets"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "olchat_master_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG = "SecretStore"
        private val lock = Any()

        fun providerKey(configId: String) = "provider_key_$configId"
        const val ELEVENLABS_KEY = "tts_elevenlabs_key"
        const val OPENAI_TTS_KEY = "tts_openai_key"
        const val OPENAI_COMPAT_TTS_KEY = "tts_openai_compat_key"
    }
}
