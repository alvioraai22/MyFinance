package com.myfinance.data

import android.content.Context
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.security.SecureRandom

/**
 * The database passphrase and optional AI key live in encrypted preferences.
 * The passphrase is random and device-bound. Clearing app storage makes the database unreadable.
 * Biometric unlock is a separate app lock. It is not the database key, so reminders can still run.
 */
class SecretStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        "myfinance_secrets",
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
        context,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun databasePassphrase(): ByteArray {
        val existing = prefs.getString(PASSPHRASE, null)
        if (existing != null) return existing.toByteArray(Charsets.UTF_8)
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val encoded = Base64.encodeToString(raw, Base64.NO_WRAP)
        prefs.edit().putString(PASSPHRASE, encoded).apply()
        return encoded.toByteArray(Charsets.UTF_8)
    }

    fun aiKey(): String = prefs.getString(AI_KEY, "").orEmpty()

    fun setAiKey(value: String) {
        prefs.edit().putString(AI_KEY, value.trim()).apply()
    }

    private companion object {
        const val PASSPHRASE = "db_passphrase"
        const val AI_KEY = "ai_key"
    }
}
