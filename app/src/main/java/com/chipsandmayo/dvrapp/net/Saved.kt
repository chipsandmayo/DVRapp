package com.chipsandmayo.dvrapp.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class DataSaver { Auto, Always, Never }

/** What the app remembers. The password is never kept, only a sign-in token, encrypted with a key held by the phone. */
class Saved(context: Context) {
    private val prefs = context.getSharedPreferences("server", Context.MODE_PRIVATE)

    var addresses: List<String>
        get() = (prefs.getString("addresses", "") ?: "").split(',').filter { it.isNotEmpty() }
        set(value) = prefs.edit().putString("addresses", value.joinToString(",")).apply()
    var fingerprint: String?
        get() = prefs.getString("fingerprint", null)
        set(value) = prefs.edit().putString("fingerprint", value).apply()
    var name: String
        get() = prefs.getString("name", "") ?: ""
        set(value) = prefs.edit().putString("name", value).apply()
    var dataSaver: DataSaver
        get() = DataSaver.entries.find { it.name == prefs.getString("saver", null) } ?: DataSaver.Auto
        set(value) = prefs.edit().putString("saver", value.name).apply()
    /** Whether this phone should show motion alerts. */
    var alerts: Boolean
        get() = prefs.getBoolean("alerts", false)
        set(value) = prefs.edit().putBoolean("alerts", value).apply()
    /** Whether the person has been offered alerts, so they're only asked once. */
    var alertsOffered: Boolean
        get() = prefs.getBoolean("offered", false)
        set(value) = prefs.edit().putBoolean("offered", value).apply()
    /** Number of the last alert shown. -1 before the first connection. */
    var lastAlert: Long
        get() = prefs.getLong("lastAlert", -1)
        set(value) = prefs.edit().putLong("lastAlert", value).apply()
    var showTime: Boolean
        get() = prefs.getBoolean("showTime", true)
        set(value) = prefs.edit().putBoolean("showTime", value).apply()
    var token: String?
        get() = prefs.getString("token", null)?.let { try { decrypt(it) } catch (e: GeneralSecurityException) { null } catch (e: IllegalArgumentException) { null } }
        set(value) = prefs.edit().putString("token", value?.let(::encrypt)).apply()

    fun forgetServer() = prefs.edit().remove("addresses").remove("fingerprint").remove("token").remove("name").apply()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("token", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("token", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(text: String): String {
        val data = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12)) }
        return String(cipher.doFinal(data, 12, data.size - 12))
    }
}
