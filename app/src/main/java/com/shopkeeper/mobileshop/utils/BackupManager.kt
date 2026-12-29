package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.net.Uri
import com.shopkeeper.mobileshop.data.db.AppDatabase
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object BackupManager {
    private const val DB_NAME = AppDatabase.DATABASE_NAME
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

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

    fun backupDatabase(context: Context, destUri: Uri): Boolean {
        return try {
            // Flush WAL journal so all committed writes are included in the main .db file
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
            val sourceFile = when {
                dbFile.exists() -> dbFile
                fallbackFile.exists() -> fallbackFile
                else -> return false
            }

            val outputStream = context.contentResolver.openOutputStream(destUri) ?: return false
            outputStream.use { output ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(output)
                }
                output.flush()
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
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

            if (!isValidSqliteFile(tempFile)) {
                tempFile.delete()
                return false
            }

            val dbFile = context.getDatabasePath(DB_NAME)
            dbFile.parentFile?.mkdirs()

            // Close active Room connections before replacing database files
            AppDatabase.closeDatabase()

            tempFile.copyTo(dbFile, overwrite = true)
            tempFile.delete()

            // Remove lingering journal/WAL/SHM files from previous session
            listOf("-wal", "-shm", "-journal").forEach { suffix ->
                val sidecar = File(dbFile.path + suffix)
                if (sidecar.exists()) sidecar.delete()
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            if (tempFile.exists()) tempFile.delete()
            false
        }
    }
}
