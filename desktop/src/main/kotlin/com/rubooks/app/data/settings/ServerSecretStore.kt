package com.rubooks.app.data.settings

import android.content.Context
import android.util.Base64
import com.rubooks.app.DesktopPaths
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface ServerSecretStore {
    fun getPassword(serverId: String): String
    fun setPassword(serverId: String, password: String)
    fun deletePassword(serverId: String)
}

/**
 * Нативная реализация для Windows 11 на базе Windows DPAPI (CryptProtectData, привязка к учётной записи пользователя Windows)
 * с резервным AES-256-GCM для Portable-режима.
 */
class KeystoreServerSecretStore(context: Context) : ServerSecretStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val decryptedCache = HashMap<String, String>()
    private var fallbackAesKey: SecretKey? = null

    override fun getPassword(serverId: String): String = synchronized(lock) {
        if (serverId.isBlank()) return ""
        decryptedCache[serverId]?.let { return it }
        val encoded = prefs.getString(keyFor(serverId), null)
        if (encoded == null) {
            decryptedCache[serverId] = ""
            return ""
        }
        val decrypted = when {
            encoded.startsWith("dpapi:") -> runCatching {
                val raw = Base64.decode(encoded.removePrefix("dpapi:"), Base64.NO_WRAP)
                String(Crypt32Util.cryptUnprotectData(raw), Charsets.UTF_8)
            }.getOrDefault("")
            encoded.startsWith("aes:") -> decryptAes(encoded.removePrefix("aes:"))
            else -> decryptAes(encoded)
        }
        decryptedCache[serverId] = decrypted
        decrypted
    }

    override fun setPassword(serverId: String, password: String) {
        if (serverId.isBlank()) return
        synchronized(lock) {
            if (password.isEmpty()) {
                decryptedCache.remove(serverId)
                prefs.edit().remove(keyFor(serverId)).apply()
                return
            }
            val encrypted = if (!DesktopPaths.isPortable) {
                runCatching {
                    val protectedBytes = Crypt32Util.cryptProtectData(password.toByteArray(Charsets.UTF_8))
                    "dpapi:" + Base64.encodeToString(protectedBytes, Base64.NO_WRAP)
                }.getOrElse {
                    encryptAes(password)?.let { "aes:$it" }
                }
            } else {
                encryptAes(password)?.let { "aes:$it" }
            }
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

    private fun encryptAes(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKeyLocked())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptAes(encoded: String): String = runCatching {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        if (raw.size <= GCM_IV_BYTES) return@runCatching ""
        val iv = raw.copyOfRange(0, GCM_IV_BYTES)
        val ct = raw.copyOfRange(GCM_IV_BYTES, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKeyLocked(), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrDefault("")

    private fun getOrCreateAesKeyLocked(): SecretKey {
        fallbackAesKey?.let { return it }
        val keyFile = File(DesktopPaths.prefsDir, ".rubooks_secret.key")
        if (keyFile.exists() && keyFile.length() == 32L) {
            val secret = SecretKeySpec(keyFile.readBytes(), "AES")
            fallbackAesKey = secret
            return secret
        }
        val gen = KeyGenerator.getInstance("AES")
        gen.init(256, SecureRandom())
        val generated = gen.generateKey()
        keyFile.parentFile?.mkdirs()
        keyFile.writeBytes(generated.encoded)
        fallbackAesKey = generated
        return generated
    }

    private fun keyFor(serverId: String): String = "srv_pwd_$serverId"

    companion object {
        private const val PREFS_NAME = "rubooks_server_secrets"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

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
