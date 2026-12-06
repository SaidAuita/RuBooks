package com.rubooks.app.data.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Хранилище паролей серверных профилей, отделённое от обычного Preferences DataStore.
 */
interface ServerSecretStore {
    fun getPassword(serverId: String): String
    fun setPassword(serverId: String, password: String)
    fun deletePassword(serverId: String)
}

/**
 * Реализация на базе Android Keystore (AES-256-GCM) и изолированного SharedPreferences-файла.
 */
class KeystoreServerSecretStore(context: Context) : ServerSecretStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val decryptedCache = HashMap<String, String>()
    private var cachedSecretKey: SecretKey? = null

    override fun getPassword(serverId: String): String = synchronized(lock) {
        if (serverId.isBlank()) return ""
        decryptedCache[serverId]?.let { return it }
        val encoded = prefs.getString(keyFor(serverId), null)
        if (encoded == null) {
            decryptedCache[serverId] = ""
            return ""
        }
        val decrypted = runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            if (raw.size <= GCM_IV_BYTES) return@runCatching ""
            val iv = raw.copyOfRange(0, GCM_IV_BYTES)
            val cipherText = raw.copyOfRange(GCM_IV_BYTES, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKeyLocked(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        }.onFailure {
            cachedSecretKey = null
        }.getOrDefault("")
        decryptedCache[serverId] = decrypted
        return decrypted
    }

    override fun setPassword(serverId: String, password: String) {
        if (serverId.isBlank()) return
        synchronized(lock) {
            if (password.isEmpty()) {
                decryptedCache.remove(serverId)
                prefs.edit().remove(keyFor(serverId)).apply()
                return
            }
            val encrypted = runCatching {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKeyLocked())
                val iv = cipher.iv
                val cipherText = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
                val combined = ByteArray(iv.size + cipherText.size)
                System.arraycopy(iv, 0, combined, 0, iv.size)
                System.arraycopy(cipherText, 0, combined, iv.size, cipherText.size)
                Base64.encodeToString(combined, Base64.NO_WRAP)
            }.onFailure {
                cachedSecretKey = null
            }.getOrNull()
            if (encrypted != null) {
                decryptedCache[serverId] = password
                prefs.edit().putString(keyFor(serverId), encrypted).apply()
            } else {
                decryptedCache.remove(serverId)
            }
        }
    }

    override fun deletePassword(serverId: String) {
        if (serverId.isBlank()) return
        synchronized(lock) {
            decryptedCache.remove(serverId)
            prefs.edit().remove(keyFor(serverId)).apply()
        }
    }

    private fun getOrCreateSecretKeyLocked(): SecretKey {
        cachedSecretKey?.let { return it }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) {
            cachedSecretKey = existing
            return existing
        }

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
        return generator.generateKey().also { cachedSecretKey = it }
    }

    private fun keyFor(serverId: String): String = "srv_pwd_$serverId"

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "rubooks_server_secrets_aes_v1"
        private const val PREFS_NAME = "rubooks_server_secrets"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * In-memory реализация для JVM-тестов и Compose Previews.
 */
class InMemoryServerSecretStore : ServerSecretStore {
    private val map = linkedMapOf<String, String>()

    @Synchronized
    override fun getPassword(serverId: String): String = map[serverId].orEmpty()

    @Synchronized
    override fun setPassword(serverId: String, password: String) {
        if (password.isEmpty()) map.remove(serverId) else map[serverId] = password
    }

    @Synchronized
    override fun deletePassword(serverId: String) {
        map.remove(serverId)
    }
}
