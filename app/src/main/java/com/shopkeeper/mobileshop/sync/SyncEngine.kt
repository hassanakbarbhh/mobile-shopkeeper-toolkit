package com.shopkeeper.mobileshop.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.*
import com.shopkeeper.mobileshop.data.db.AppDatabase
import com.shopkeeper.mobileshop.data.db.entity.OutboxOperation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object SyncEngine {
    private const val TAG = "SyncEngine"

    private val initialized = AtomicBoolean(false)
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _syncState = MutableStateFlow<SyncState>(SyncState.Synced())
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val db = AppDatabase.getDatabase(appContext)
        val outboxDao = db.outboxDao()

        // Recover any operations stranded in UPLOADING from a previous interrupted run
        engineScope.launch {
            runCatching { outboxDao.resetStuckUploading() }
                .onFailure { Log.w(TAG, "Failed recovering stuck outbox ops", it) }
        }

        // Monitor pending count
        engineScope.launch {
            outboxDao.getPendingCount().collect { count ->
                val isOnline = isNetworkAvailable(appContext)
                if (!isOnline) {
                    _syncState.value = SyncState.Offline(count)
                } else if (count > 0) {
                    _syncState.value = SyncState.Pending(pendingCount = count)
                    scheduleSync(appContext, forceReplace = false)
                } else {
                    val completed = runCatching { outboxDao.getCompletedCount().first() }.getOrDefault(0)
                    val downloaded = SyncPreferences.getDownloadedCount(appContext)
                    val lastSync = SyncPreferences.getLastSyncTimestamp(appContext)
                    _syncState.value = SyncState.Synced(
                        lastSyncTimestamp = if (lastSync > 0L) lastSync else System.currentTimeMillis(),
                        syncedItemsCount = completed + downloaded
                    )
                }
            }
        }

        // Setup periodic background sync (every 6 hours when connected)
        val periodicWork = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        runCatching {
            WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                "PeriodicShopkeeperSync",
                ExistingPeriodicWorkPolicy.KEEP,
                periodicWork
            )
        }.onFailure {
            Log.w(TAG, "WorkManager unavailable; skipping periodic sync scheduling", it)
        }
    }

    fun enqueueOperation(context: Context, operation: OutboxOperation) {
        val appContext = context.applicationContext
        engineScope.launch {
            try {
                val db = AppDatabase.getDatabase(appContext)
                // Stamp real runtime identity if operation has default placeholders
                val stampedOp = if (operation.shopId == "SHOP_DEFAULT" || operation.deviceId == "DEVICE_DEFAULT") {
                    operation.copy(
                        deviceId = ShopIdentityManager.getDeviceId(appContext),
                        shopId = ShopIdentityManager.getShopId(appContext),
                        userId = if (operation.userId == "USER_DEFAULT") ShopIdentityManager.getUserId(appContext) else operation.userId
                    )
                } else {
                    operation
                }

                db.outboxDao().insert(stampedOp)
                Log.d(TAG, "Enqueued Outbox event: ${stampedOp.operationType} (${stampedOp.entityId}) [shop=${stampedOp.shopId}, dev=${stampedOp.deviceId}]")
                scheduleSync(appContext, forceReplace = false)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to enqueue operation", e)
            }
        }
    }

    fun triggerSyncNow(context: Context) {
        val appContext = context.applicationContext
        _syncState.value = SyncState.Pending(message = "Synchronizing with Cloud Firestore...", pendingCount = 1)
        scheduleSync(appContext, forceReplace = true)
    }

    private fun scheduleSync(context: Context, forceReplace: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val syncRequest = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(
                SyncWorker.WORK_NAME,
                if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                syncRequest
            )
        }.onFailure {
            Log.w(TAG, "WorkManager unavailable; skipping one-time sync scheduling", it)
        }
    }

    fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
