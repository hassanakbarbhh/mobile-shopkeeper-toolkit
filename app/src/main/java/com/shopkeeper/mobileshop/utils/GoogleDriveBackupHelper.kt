package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Helper for backing up & restoring encrypted shop databases directly inside
 * the user's OWN Google Drive using Android's Storage Access Framework (SAF).
 *
 * Benefits:
 * - Zero extra billing or server storage — uses the user's own Google Drive quota.
 * - Zero third-party access — AES-256-GCM (.mskp) encrypted before leaving the device.
 * - Remembers the linked Drive document URI for 1-tap re-sync / overwrite.
 */
object GoogleDriveBackupHelper {

    private const val GDRIVE_PACKAGE = "com.google.android.apps.docs"
    private const val GDRIVE_AUTHORITY_HINT = "content://com.google.android.apps.docs.storage/document/acc%3D1%3Bdoc%3Dencoded%3Droot"

    fun isGoogleDriveInstalled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    GDRIVE_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(GDRIVE_PACKAGE, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun defaultBackupFileName(shopName: String, encrypted: Boolean = true): String {
        val safeShop = shopName.trim()
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .take(24)
            .ifBlank { "MobileShop" }
        val ext = if (encrypted) "mskp" else "db"
        return "${safeShop}_GDrive_Backup.$ext"
    }

    fun buildCreateDriveBackupIntent(context: Context, fileName: String): Intent {
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, fileName)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            if (isGoogleDriveInstalled(context)) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(GDRIVE_AUTHORITY_HINT))
            }
        }
    }

    fun buildOpenDriveBackupIntent(context: Context): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            if (isGoogleDriveInstalled(context)) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(GDRIVE_AUTHORITY_HINT))
            }
        }
    }

    fun persistDriveUri(context: Context, uri: Uri, resultFlags: Int): String {
        val takeFlags = (resultFlags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
            .let { if (it == 0) (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) else it }
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, takeFlags)
        }
        val name = queryDisplayName(context, uri).ifBlank { "MobileShop_GDrive_Backup.mskp" }
        AppPreferences.setGoogleDriveBackupUri(context, uri.toString())
        AppPreferences.setGoogleDriveBackupName(context, name)
        return name
    }

    fun queryDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx).orEmpty() else ""
                } else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    fun isLinkedUriAccessible(context: Context, uriString: String): Boolean {
        if (uriString.isBlank()) return false
        return runCatching {
            val uri = Uri.parse(uriString)
            val persisted = context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isWritePermission
            }
            if (!persisted) return@runCatching false
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                it.moveToFirst()
            } ?: false
        }.getOrDefault(false)
    }

    fun formatLastSyncLabel(timestampMs: Long): String {
        if (timestampMs <= 0L) return "Not synced yet"
        val fmt = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
        return fmt.format(Date(timestampMs))
    }
}
