package ru.mailmind.app.data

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

object SecretKeys {
    const val LEGACY_AI_API_KEY = "ai_api_key"
    fun aiApiKey(presetId: String): String = "ai_api_key_$presetId"
    fun accountPassword(accountId: Long): String = "account_password_$accountId"
}

/**
 * Пароли и API-ключи шифруются ключом AES-256 из Android Keystore.
 * В SharedPreferences попадает только шифротекст.
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("mailmind_secret_values", Context.MODE_PRIVATE)
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized
    fun put(name: String, value: String) {
        prefs.edit().putString(name, encrypt(value)).apply()
    }

    @Synchronized
    fun get(name: String): String? {
        val encoded = prefs.getString(name, null) ?: return null
        return runCatching { decrypt(encoded) }.getOrNull()
    }

    @Synchronized
    fun remove(name: String) {
        prefs.edit().remove(name).apply()
    }

    @Synchronized
    fun has(name: String): Boolean = prefs.contains(name)

    private fun getOrCreateKey(): SecretKey {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, AndroidKeyStoreProvider)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val data = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$iv:$data"
    }

    private fun decrypt(encoded: String): String {
        val (ivPart, dataPart) = encoded.split(':', limit = 2).takeIf { it.size == 2 }
            ?: error("Некорректный формат шифротекста")
        val iv = Base64.decode(ivPart, Base64.NO_WRAP)
        val data = Base64.decode(dataPart, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), StandardCharsets.UTF_8)
    }

    private companion object {
        const val KEY_ALIAS = "mailmind_secrets_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val AndroidKeyStoreProvider = "AndroidKeyStore"
    }
}
