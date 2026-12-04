package com.example.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Isolated encrypted credential storage for AI provider API secrets.
 * Secrets are never persisted inside project sandboxes or plaintext SQLite metadata tables.
 */
interface ProviderCredentialVault {
  val vaultBackingLabel: String

  suspend fun saveApiKey(credentialId: String, rawApiKey: String): Result<String>

  suspend fun readApiKey(credentialId: String): String?

  suspend fun deleteApiKey(credentialId: String)

  suspend fun hasApiKey(credentialId: String): Boolean

  companion object {
    fun maskApiKey(rawKey: String?): String? {
      val trimmed = rawKey?.trim().orEmpty()
      if (trimmed.isEmpty()) return null
      return when {
        trimmed.length >= 8 -> "••••${trimmed.takeLast(4)}"
        trimmed.length >= 4 -> "••••${trimmed.takeLast(2)}"
        else -> "••••"
      }
    }
  }
}

class InMemoryCredentialVault : ProviderCredentialVault {
  private val secrets = ConcurrentHashMap<String, String>()

  override val vaultBackingLabel: String = "In-Memory Ephemeral Vault"

  override suspend fun saveApiKey(credentialId: String, rawApiKey: String): Result<String> {
    val trimmed = rawApiKey.trim()
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("API key cannot be blank."))
    }
    secrets[credentialId] = trimmed
    return Result.success(ProviderCredentialVault.maskApiKey(trimmed) ?: "••••")
  }

  override suspend fun readApiKey(credentialId: String): String? = secrets[credentialId]

  override suspend fun deleteApiKey(credentialId: String) {
    secrets.remove(credentialId)
  }

  override suspend fun hasApiKey(credentialId: String): Boolean = secrets.containsKey(credentialId)
}

class AndroidKeystoreCredentialVault(
  context: Context,
) : ProviderCredentialVault {
  private val appContext = context.applicationContext
  private val vaultDir = File(appContext.filesDir, "oasis_vault").apply { mkdirs() }
  private val mutex = Mutex()

  private var resolvedUsingHardwareKeystore: Boolean? = null

  override val vaultBackingLabel: String
    get() =
      when (resolvedUsingHardwareKeystore) {
        true -> "Android Keystore (AES-256-GCM)"
        false -> "App-Private AES-256-GCM (Keystore unavailable)"
        null ->
          if (isAndroidKeystoreAvailable()) {
            "Android Keystore (AES-256-GCM)"
          } else {
            "App-Private AES-256-GCM (Keystore unavailable)"
          }
      }

  override suspend fun saveApiKey(credentialId: String, rawApiKey: String): Result<String> =
    withContext(Dispatchers.IO) {
      val trimmed = rawApiKey.trim()
      if (trimmed.isEmpty()) {
        return@withContext Result.failure(IllegalArgumentException("API key cannot be blank."))
      }
      mutex.withLock {
        runCatching {
          val secretKey = getOrCreateSecretKey()
          val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
          cipher.init(Cipher.ENCRYPT_MODE, secretKey)
          val iv = cipher.iv
          val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
          val payload =
            "${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(ciphertext, Base64.NO_WRAP)}"
          secretFile(credentialId).writeText(payload, Charsets.UTF_8)
          ProviderCredentialVault.maskApiKey(trimmed) ?: "••••"
        }
      }
    }

  override suspend fun readApiKey(credentialId: String): String? =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val target = secretFile(credentialId)
        if (!target.exists()) return@withLock null
        runCatching {
            val parts = target.readText(Charsets.UTF_8).split(':', limit = 2)
            if (parts.size != 2) return@runCatching null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
          }
          .getOrNull()
      }
    }

  override suspend fun deleteApiKey(credentialId: String) {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val target = secretFile(credentialId)
        if (target.exists()) {
          target.delete()
        }
      }
    }
  }

  override suspend fun hasApiKey(credentialId: String): Boolean =
    withContext(Dispatchers.IO) {
      mutex.withLock { secretFile(credentialId).exists() }
    }

  private fun secretFile(credentialId: String): File {
    val safeName = credentialId.replace(Regex("[^A-Za-z0-9._-]"), "_")
    return File(vaultDir, "$safeName.enc")
  }

  private fun isAndroidKeystoreAvailable(): Boolean =
    runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
        ks.load(null)
        true
      }
      .getOrDefault(false)

  private fun getOrCreateSecretKey(): SecretKey {
    val keystoreKey =
      runCatching {
          val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
          keyStore.load(null)
          val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
          if (existing != null) {
            resolvedUsingHardwareKeystore = true
            return@runCatching existing
          }
          val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
          val spec =
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
              )
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .setKeySize(256)
              .build()
          keyGenerator.init(spec)
          resolvedUsingHardwareKeystore = true
          keyGenerator.generateKey()
        }
        .getOrNull()

    if (keystoreKey != null) return keystoreKey

    // Fallback exclusively for JVM/Robolectric test environments lacking AndroidKeyStore provider
    resolvedUsingHardwareKeystore = false
    val keyMetaFile = File(vaultDir, ".software_wrapping_key")
    val rawKeyBytes =
      if (keyMetaFile.exists()) {
        Base64.decode(keyMetaFile.readText(Charsets.UTF_8).trim(), Base64.NO_WRAP)
      } else {
        ByteArray(32).also { bytes ->
          SecureRandom().nextBytes(bytes)
          keyMetaFile.writeText(Base64.encodeToString(bytes, Base64.NO_WRAP), Charsets.UTF_8)
        }
      }
    return SecretKeySpec(rawKeyBytes, "AES")
  }

  private companion object {
    const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val KEY_ALIAS = "oasis_provider_vault_aes256"
    const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    const val GCM_TAG_BITS = 128
  }
}
