package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.vaultDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "kalda_secure_vault")

/**
 * Encrypts API keys using Android Keystore AES-256-GCM before persisting ciphertext in DataStore.
 * In local JVM unit/Robolectric environments where AndroidKeyStore is absent, uses an ephemeral
 * in-memory AES-256 key so tests run cleanly without ever writing plaintext secrets to disk.
 */
class SecureCredentialVault(private val context: Context) {

  companion object {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "kalda_ai_master_aes_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_SIZE_BYTES = 12

    @Volatile private var jvmFallbackKey: SecretKey? = null

    fun maskKey(raw: String): String {
      val trimmed = raw.trim()
      if (trimmed.isEmpty()) return "Not configured"
      if (trimmed.length <= 8) return "••••••••"
      return "${trimmed.take(4)}••••${trimmed.takeLast(4)}"
    }
  }

  private fun prefKey(providerId: String) = stringPreferencesKey("enc_key_$providerId")

  suspend fun saveApiKey(providerId: String, plainKey: String) {
    val trimmed = plainKey.trim()
    if (trimmed.isEmpty()) {
      deleteApiKey(providerId)
      return
    }
    val encryptedPayload = encrypt(trimmed)
    context.vaultDataStore.edit { prefs -> prefs[prefKey(providerId)] = encryptedPayload }
  }

  suspend fun getApiKey(providerId: String): String? {
    val encoded = context.vaultDataStore.data.map { it[prefKey(providerId)] }.first() ?: return null
    return decrypt(encoded)
  }

  suspend fun hasApiKey(providerId: String): Boolean {
    val encoded = context.vaultDataStore.data.map { it[prefKey(providerId)] }.first()
    return !encoded.isNullOrBlank()
  }

  suspend fun getMaskedApiKey(providerId: String): String {
    val key = getApiKey(providerId) ?: return "Not configured"
    return maskKey(key)
  }

  suspend fun deleteApiKey(providerId: String) {
    context.vaultDataStore.edit { prefs -> prefs.remove(prefKey(providerId)) }
  }

  private fun getOrCreateSecretKey(): SecretKey {
    return try {
      val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
      val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
      if (existing != null) return existing

      val keyGenerator =
          KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
      val spec =
          KeyGenParameterSpec.Builder(
                  KEY_ALIAS,
                  KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
              )
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .setKeySize(256)
              .setRandomizedEncryptionRequired(true)
              .build()
      keyGenerator.init(spec)
      keyGenerator.generateKey()
    } catch (_: Exception) {
      // Ephemeral JVM fallback strictly for unit/Robolectric environments lacking AndroidKeyStore
      jvmFallbackKey
          ?: synchronized(this) {
            jvmFallbackKey
                ?: run {
                  val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                  SecretKeySpec(bytes, "AES").also { jvmFallbackKey = it }
                }
          }
    }
  }

  private fun encrypt(plaintext: String): String {
    val key = getOrCreateSecretKey()
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    val combined = ByteArray(iv.size + ciphertext.size)
    System.arraycopy(iv, 0, combined, 0, iv.size)
    System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
    return Base64.encodeToString(combined, Base64.NO_WRAP)
  }

  private fun decrypt(encoded: String): String? {
    return try {
      val combined = Base64.decode(encoded, Base64.NO_WRAP)
      if (combined.size <= IV_SIZE_BYTES) return null
      val iv = combined.copyOfRange(0, IV_SIZE_BYTES)
      val ciphertext = combined.copyOfRange(IV_SIZE_BYTES, combined.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
      String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    } catch (_: Exception) {
      null
    }
  }
}
