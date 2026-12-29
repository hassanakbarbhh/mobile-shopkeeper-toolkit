package com.shopkeeper.mobileshop.sync

import android.content.Context
import android.util.Log
import com.shopkeeper.mobileshop.data.db.entity.OutboxOperation
import org.json.JSONObject

object QueueBasedSyncManager {
    private const val TAG = "QueueSync"
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
        SyncEngine.init(context.applicationContext)
    }

    fun enqueue(path: String, data: Map<String, Any>) {
        val context = appContext
        if (context == null) {
            Log.w(TAG, "QueueBasedSyncManager not initialized; dropping enqueue for $path")
            return
        }
        val segments = path.trim('/').split("/")
        val entityType = segments.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "record"
        val entityId = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: System.currentTimeMillis().toString()
        val payload = JSONObject(data).toString()

        val op = ShopIdentityManager.buildOutboxOperation(
            context = context,
            operationType = "SYNC_${entityType.uppercase()}",
            entityType = entityType,
            entityId = entityId,
            payloadJson = payload
        )
        SyncEngine.enqueueOperation(context, op)
    }
}
