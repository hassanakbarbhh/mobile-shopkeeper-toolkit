package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DatabaseBackupManager {
    companion object {
        suspend fun performBackup(context: Context, uri: Uri): Boolean {
            return withContext(Dispatchers.IO) {
                BackupManager.backupDatabase(context, uri)
            }
        }

        suspend fun performRestore(context: Context, uri: Uri): Boolean {
            return withContext(Dispatchers.IO) {
                BackupManager.restoreDatabase(context, uri)
            }
        }
    }
}
