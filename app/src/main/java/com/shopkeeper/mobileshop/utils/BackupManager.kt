package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.net.Uri
import com.shopkeeper.mobileshop.data.db.AppDatabase
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object BackupManager {
    private const val DB_NAME = AppDatabase.DATABASE_NAME
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private val ENC_MAGIC = "MSKPENC1".toByteArray(Charsets.US_ASCII)
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERS = 120_000
    private const val WEEKLY_MS = 7L * 24 * 60 * 60 * 1000L

    private fun isValidSqliteFile(file: File): Boolean {
        if (!file.exists() || file.length() < 100L) return false
        return try {
            val header = ByteArray(SQLITE_MAGIC.size)
            FileInputStream(file).use { input ->
                val read = input.read(header)
                read == SQLITE_MAGIC.size && header.contentEquals(SQLITE_MAGIC)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, PBKDF2_ITERS, 256)
        return try {
            val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    fun isBackupOverdue(context: Context): Boolean {
        if (!AppPreferences.isBackupReminderEnabled(context)) return false
        val last = AppPreferences.getLastBackupTimestamp(context)
        if (last <= 0L) return true
        return (System.currentTimeMillis() - last) >= WEEKLY_MS
    }

    fun daysSinceLastBackup(context: Context): Long {
        val last = AppPreferences.getLastBackupTimestamp(context)
        if (last <= 0L) return -1L
        return ((System.currentTimeMillis() - last) / (24L * 60 * 60 * 1000L)).coerceAtLeast(0L)
    }

    private fun checkpointAndLocateDb(context: Context): File? {
        runCatching {
            val db = AppDatabase.getDatabase(context).openHelper.writableDatabase
            db.query("PRAGMA wal_checkpoint(FULL)").use { cursor ->
                if (cursor.moveToFirst()) {
                    // checkpoint completed
                }
            }
        }
        val dbFile = context.getDatabasePath(DB_NAME)
        val fallbackFile = context.getDatabasePath("shopkeeper_db")
        return when {
            dbFile.exists() -> dbFile
            fallbackFile.exists() -> fallbackFile
            else -> null
        }
    }

    fun backupDatabase(context: Context, destUri: Uri): Boolean {
        return try {
            val sourceFile = checkpointAndLocateDb(context) ?: return false
            val outputStream = context.contentResolver.openOutputStream(destUri) ?: return false
            outputStream.use { output ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(output)
                }
                output.flush()
            }
            AppPreferences.setLastBackupTimestamp(context, System.currentTimeMillis())
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * Encrypts the WAL-checkpointed SQLite database with AES-256-GCM (PBKDF2-HMAC-SHA256, 120k iters).
     * File format: [8-byte magic MSKPENC1][16-byte salt][12-byte IV][ciphertext + GCM tag].
     */
    fun backupDatabaseEncrypted(context: Context, destUri: Uri, passphrase: String): Boolean {
        if (passphrase.length < 6) return false
        return try {
            val sourceFile = checkpointAndLocateDb(context) ?: return false
            val plainBytes = sourceFile.readBytes()
            val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
            val key = deriveAesKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            val encrypted = cipher.doFinal(plainBytes)

            val outputStream = context.contentResolver.openOutputStream(destUri) ?: return false
            outputStream.use { output ->
                output.write(ENC_MAGIC)
                output.write(salt)
                output.write(iv)
                output.write(encrypted)
                output.flush()
            }
            AppPreferences.setLastBackupTimestamp(context, System.currentTimeMillis())
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun isEncryptedBackup(context: Context, sourceUri: Uri): Boolean {
        return try {
            val header = ByteArray(ENC_MAGIC.size)
            val input = context.contentResolver.openInputStream(sourceUri) ?: return false
            input.use { it.read(header) == ENC_MAGIC.size && header.contentEquals(ENC_MAGIC) }
        } catch (_: Exception) {
            false
        }
    }

    fun restoreDatabase(context: Context, sourceUri: Uri): Boolean {
        val tempFile = File(context.cacheDir, "${DB_NAME}_restore_temp")
        return try {
            val inputStream = context.contentResolver.openInputStream(sourceUri) ?: return false
            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            }
            installValidatedTempDb(context, tempFile)
        } catch (e: Exception) {
            e.printStackTrace()
            if (tempFile.exists()) tempFile.delete()
            false
        }
    }

    fun restoreDatabaseEncrypted(context: Context, sourceUri: Uri, passphrase: String): Boolean {
        if (passphrase.isEmpty()) return false
        val tempFile = File(context.cacheDir, "${DB_NAME}_restore_enc_temp")
        return try {
            val inputStream = context.contentResolver.openInputStream(sourceUri) ?: return false
            val allBytes = inputStream.use { it.readBytes() }
            val headerLen = ENC_MAGIC.size + SALT_LEN + IV_LEN
            if (allBytes.size <= headerLen + 16) return false

            val magic = allBytes.copyOfRange(0, ENC_MAGIC.size)
            if (!magic.contentEquals(ENC_MAGIC)) return false

            val salt = allBytes.copyOfRange(ENC_MAGIC.size, ENC_MAGIC.size + SALT_LEN)
            val iv = allBytes.copyOfRange(ENC_MAGIC.size + SALT_LEN, headerLen)
            val ciphertext = allBytes.copyOfRange(headerLen, allBytes.size)

            val key = deriveAesKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            val decrypted = cipher.doFinal(ciphertext)
            FileOutputStream(tempFile).use { it.write(decrypted) }

            installValidatedTempDb(context, tempFile)
        } catch (e: Exception) {
            e.printStackTrace()
            if (tempFile.exists()) tempFile.delete()
            false
        }
    }

    private fun installValidatedTempDb(context: Context, tempFile: File): Boolean {
        if (!isValidSqliteFile(tempFile)) {
            tempFile.delete()
            return false
        }
        val dbFile = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        AppDatabase.closeDatabase()
        tempFile.copyTo(dbFile, overwrite = true)
        tempFile.delete()
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(dbFile.path + suffix)
            if (sidecar.exists()) sidecar.delete()
        }
        return true
    }
}
