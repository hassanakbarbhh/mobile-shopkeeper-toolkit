package com.shopkeeper.mobileshop.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object SecureStorage {

    private const val PREFS = "shop_encrypted_security_store"
    private const val SALT_KEY = "device_security_salt"
    private const val PBKDF2_ITERATIONS = 120000
    private const val LEGACY_PBKDF2_ITERATIONS = 10000
    private const val PBKDF2_SALT_BYTES = 16
    private const val PBKDF2_KEY_LENGTH = 256
    private const val GCM_TAG_LENGTH = 128
    private const val GCM_IV_LENGTH = 12
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "shopkeeper_nonexportable_master_key"

    // Legacy device-wide salt retained only for backward-compatible verification/decryption
    private fun getOrCreateSalt(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var salt = prefs.getString(SALT_KEY, null)
        if (salt == null) {
            val random = ByteArray(16)
            SecureRandom().nextBytes(random)
            salt = Base64.encodeToString(random, Base64.NO_WRAP)
            prefs.edit().putString(SALT_KEY, salt).apply()
        }
        return salt
    }

    /**
     * Obtains or generates a hardware-backed non-exportable AES-256 key from Android Keystore.
     */
    @Synchronized
    private fun getOrCreateKeystoreKey(context: Context): SecretKey {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
                if (entry != null) {
                    return entry.secretKey
                }
            }

            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE
            )
            val keyGenSpec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()

            keyGenerator.init(keyGenSpec)
            keyGenerator.generateKey()
        } catch (e: Throwable) {
            throw SecurityException("Failed to access or generate non-exportable hardware-backed key in AndroidKeyStore: ${e.message}", e)
        }
    }

    private fun derivePbkdf2(rawPassword: String, saltBytes: ByteArray, iterations: Int): ByteArray {
        val chars = rawPassword.toCharArray()
        val spec = PBEKeySpec(chars, saltBytes, iterations, PBKDF2_KEY_LENGTH)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    /**
     * Hashes password using PBKDF2-HMAC-SHA256 with a unique per-password 128-bit salt.
     * Format: pbkdf2:<iterations>:<saltBase64>:<hashHex>
     */
    fun hashPassword(context: Context, rawPassword: String): String {
        val saltBytes = ByteArray(PBKDF2_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = derivePbkdf2(rawPassword, saltBytes, PBKDF2_ITERATIONS)
        val saltB64 = Base64.encodeToString(saltBytes, Base64.NO_WRAP)
        val hex = hash.joinToString("") { "%02x".format(it) }
        return "pbkdf2:$PBKDF2_ITERATIONS:$saltB64:$hex"
    }

    /**
     * Verifies raw password against stored hash in constant time.
     * Supports per-password salted PBKDF2, legacy device-salted PBKDF2, and legacy SHA-256.
     */
    fun verifyPassword(context: Context, rawPassword: String, storedHash: String): Boolean {
        if (storedHash.isBlank() || rawPassword.isBlank()) return false
        return try {
            if (storedHash.startsWith("pbkdf2:")) {
                val payload = storedHash.removePrefix("pbkdf2:")
                val parts = payload.split(":")
                if (parts.size == 3) {
                    val iterations = parts[0].toIntOrNull() ?: return false
                    if (iterations <= 0 || iterations > 1_000_000) return false
                    val saltBytes = Base64.decode(parts[1], Base64.NO_WRAP)
                    val expectedHex = parts[2]
                    val computedHex = derivePbkdf2(rawPassword, saltBytes, iterations)
                        .joinToString("") { "%02x".format(it) }
                    MessageDigest.isEqual(
                        computedHex.toByteArray(Charsets.UTF_8),
                        expectedHex.toByteArray(Charsets.UTF_8)
                    )
                } else if (parts.size == 1) {
                    // Legacy device-salted PBKDF2 hash format: pbkdf2:<hex>
                    val saltBytes = getOrCreateSalt(context).toByteArray(Charsets.UTF_8)
                    val computed = "pbkdf2:" + derivePbkdf2(rawPassword, saltBytes, LEGACY_PBKDF2_ITERATIONS)
                        .joinToString("") { "%02x".format(it) }
                    MessageDigest.isEqual(
                        computed.toByteArray(Charsets.UTF_8),
                        storedHash.toByteArray(Charsets.UTF_8)
                    )
                } else {
                    false
                }
            } else {
                // Backward compatibility for legacy salted SHA-256
                val salt = getOrCreateSalt(context)
                val combined = "$salt:$rawPassword"
                val digest = MessageDigest.getInstance("SHA-256")
                val shaHex = digest.digest(combined.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                MessageDigest.isEqual(
                    shaHex.toByteArray(Charsets.UTF_8),
                    storedHash.toByteArray(Charsets.UTF_8)
                )
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Authenticated AES-GCM encryption using Android Keystore non-exportable key.
     * Fails closed on any cryptographic or hardware error without silently downgrading to plaintext.
     */
    fun encryptString(context: Context, plainText: String): String {
        if (plainText.isEmpty()) return ""
        return try {
            val secretKey = getOrCreateKeystoreKey(context)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv ?: ByteArray(GCM_IV_LENGTH).also { SecureRandom().nextBytes(it) }
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val encB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "gcm:$ivB64:$encB64"
        } catch (e: Throwable) {
            // Fail closed: never downgrade to plaintext or Base64 on failure
            throw SecurityException("Encryption failed: device encryption operation could not be completed securely", e)
        }
    }

    /**
     * Decrypts AES-GCM ciphertext using Android Keystore key, with backward compatibility for legacy records.
     * Fails closed if ciphertext cannot be authenticated.
     */
    fun decryptString(context: Context, cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        return try {
            if (cipherText.startsWith("gcm:")) {
                val parts = cipherText.removePrefix("gcm:").split(":")
                if (parts.size != 2) throw IllegalArgumentException("Invalid GCM format")
                val iv = Base64.decode(parts[0], Base64.NO_WRAP)
                val enc = Base64.decode(parts[1], Base64.NO_WRAP)
                val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH, iv)

                try {
                    // Decrypt using Keystore key
                    val secretKey = getOrCreateKeystoreKey(context)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec)
                    String(cipher.doFinal(enc), Charsets.UTF_8)
                } catch (keystoreEx: Throwable) {
                    // Backward compatibility: decrypt legacy salt-derived AES-GCM
                    val salt = getOrCreateSalt(context).toByteArray(Charsets.UTF_8).copyOf(16)
                    val legacyKeySpec = SecretKeySpec(salt, "AES")
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, legacyKeySpec, gcmSpec)
                    String(cipher.doFinal(enc), Charsets.UTF_8)
                }
            } else if (cipherText.contains(":")) {
                // Backward compatibility: legacy CBC format
                val parts = cipherText.split(":")
                val iv = Base64.decode(parts[0], Base64.NO_WRAP)
                val enc = Base64.decode(parts[1], Base64.NO_WRAP)
                val salt = getOrCreateSalt(context).toByteArray(Charsets.UTF_8).copyOf(16)
                val keySpec = SecretKeySpec(salt, "AES")
                val ivSpec = IvParameterSpec(iv)

                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec)
                String(cipher.doFinal(enc), Charsets.UTF_8)
            } else {
                throw IllegalArgumentException("Unrecognized ciphertext format")
            }
        } catch (e: Throwable) {
            throw SecurityException("Decryption failed: authenticated ciphertext could not be verified or decrypted", e)
        }
    }
}
