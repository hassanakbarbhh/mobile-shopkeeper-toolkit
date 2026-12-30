package com.shopkeeper.mobileshop.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.shopkeeper.mobileshop.data.db.AppDatabase
import com.shopkeeper.mobileshop.data.db.entity.OutboxOperation
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val TAG = "SyncWorker"
        const val WORK_NAME = "ShopkeeperOutboxSyncWork"
    }

    override suspend fun doWork(): Result {
        Log.d(TAG, "Starting Bidirectional Cloud Firestore Synchronization...")
        val authUser = runCatching {
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
        }.getOrNull()
        if (authUser == null) {
            Log.d(TAG, "Skipping cloud sync: no authenticated Firebase user.")
            return Result.success()
        }

        val db = AppDatabase.getDatabase(applicationContext)
        val outboxDao = db.outboxDao()

        val pendingOperations = outboxDao.getPendingList()
        val shopId = ShopIdentityManager.getShopId(applicationContext)
        val firestore = try {
            FirebaseFirestore.getInstance()
        } catch (e: Exception) {
            Log.e(TAG, "Cloud Firestore unavailable", e)
            null
        }

        var anyFailure = false

        if (firestore != null) {
            // 1. UPLOAD PHASE: Send local Room Outbox changes to Cloud Firestore
            for (op in pendingOperations) {
                try {
                    outboxDao.updateStatus(op.eventId, OutboxOperation.STATUS_UPLOADING, null)

                    val collectionName = when (op.entityType.lowercase()) {
                        "sale" -> "sales"
                        "product" -> "products"
                        "customer" -> "customers"
                        "repair" -> "repairs"
                        "payment" -> "payments"
                        "purchase" -> "purchases"
                        "expense" -> "expenses"
                        "imeiasset", "imei" -> "imei_assets"
                        "cashclosing" -> "cash_closing"
                        else -> op.entityType.lowercase() + "s"
                    }

                    val dataMap = mutableMapOf<String, Any>()

                    // Parse payload JSON into Firestore-compatible Maps/Lists/primitives (skipping JSONObject.NULL)
                    runCatching {
                        val json = JSONObject(op.payloadJson)
                        val keys = json.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val converted = convertJsonValue(json.get(key))
                            if (converted != null) {
                                dataMap[key] = converted
                            }
                        }
                    }

                    // Enforce required security audit keys
                    dataMap["createdAt"] = op.createdAt
                    dataMap["updatedAt"] = System.currentTimeMillis()
                    dataMap["eventId"] = op.eventId
                    dataMap["operationType"] = op.operationType
                    dataMap["entityType"] = op.entityType
                    dataMap["entityId"] = op.entityId
                    dataMap["deviceId"] = op.deviceId
                    dataMap["userId"] = op.userId
                    dataMap["shopId"] = op.shopId
                    dataMap["lastModifiedBy"] = op.userId
                    dataMap["lastModifiedDevice"] = op.deviceId
                    if (!dataMap.containsKey("cloudId")) {
                        dataMap["cloudId"] = op.entityId
                    }

                    if (op.operationType.startsWith("DELETE_") || op.operationType.startsWith("OP_DELETE") || op.operationType.contains("_DELETE")) {
                        dataMap["isDeleted"] = true
                        dataMap["deletedAt"] = System.currentTimeMillis()
                    }

                    val docRef = firestore.collection("shops")
                        .document(op.shopId)
                        .collection(collectionName)
                        .document(op.entityId)

                    val localVer = (dataMap["version"] as? Number)?.toLong() ?: 1L

                    // Optimistic concurrency control & entity-specific conflict resolution via Firestore transaction:
                    // Verifies that concurrent remote edits don't overwrite blindly without version consistency and semantic checks.
                    firestore.runTransaction { tx ->
                        val snapshot = tx.get(docRef)
                        val authUid = runCatching {
                            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                        }.getOrNull()
                        if (!authUid.isNullOrBlank()) {
                            dataMap["lastModifiedBy"] = authUid
                            if (!snapshot.exists()) {
                                dataMap["userId"] = authUid
                            }
                        }
                        if (!snapshot.exists()) {
                            dataMap["version"] = localVer.coerceIn(1L, 1_000_000_000L)
                        }
                        if (snapshot.exists()) {
                            // Preserve immutable creation/attribution metadata for Firestore rules compatibility
                            snapshot.getLong("createdAt")?.let { dataMap["createdAt"] = it }
                            if (snapshot.contains("userId")) {
                                val existingUserId = snapshot.get("userId")
                                if (existingUserId != null) {
                                    dataMap["userId"] = existingUserId
                                } else {
                                    dataMap.remove("userId")
                                }
                            } else if (!authUid.isNullOrBlank()) {
                                dataMap["userId"] = authUid
                            }

                            val remoteVer = (snapshot.getLong("version") ?: 1L).coerceAtLeast(0L)
                            val remoteUpdated = snapshot.getLong("updatedAt") ?: 0L
                            val localUpdated = (dataMap["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()

                            // Advance version deterministically within Firestore rule max +100 cap
                            if (remoteVer > localVer && remoteUpdated > localUpdated) {
                                Log.w(TAG, "Concurrent remote edit detected on ${op.entityType}/${op.entityId}: remoteVer=$remoteVer, localVer=$localVer. Merging changes semantically.")
                            }
                            dataMap["version"] = (remoteVer + 1L).coerceAtMost(1_000_000_000L)

                            // Entity-Specific Semantic Rules:
                            when (op.entityType) {
                                "Sale", "CashClosing" -> {
                                    // Financial and cash shift logs are strictly immutable once written; preserve original financials
                                    val originalFinalAmount = snapshot.getDouble("finalAmount") ?: snapshot.getDouble("totalAmount")
                                    if (originalFinalAmount != null && originalFinalAmount > 0.0) {
                                        dataMap["finalAmount"] = originalFinalAmount
                                        snapshot.getDouble("totalAmount")?.let { dataMap["totalAmount"] = it }
                                    }
                                }
                                "ImeiAsset" -> {
                                    // State machine: Once an IMEI is SOLD, it cannot regress to IN_STOCK without explicit return
                                    val remoteStatus = snapshot.getString("currentStatus") ?: ""
                                    val localStatus = dataMap["currentStatus"]?.toString() ?: ""
                                    if (remoteStatus.equals("SOLD", ignoreCase = true) && !localStatus.equals("SOLD", ignoreCase = true)) {
                                        // Keep remote SOLD status
                                        dataMap["currentStatus"] = "SOLD"
                                        snapshot.getString("customerName")?.let { dataMap["customerName"] = it }
                                    }
                                }
                                "Repair" -> {
                                    // State machine progression: Prevent regression from DELIVERED or COMPLETED
                                    val remoteStatus = snapshot.getString("status") ?: ""
                                    val localStatus = dataMap["status"]?.toString() ?: ""
                                    val stages = listOf("RECEIVED", "DIAGNOSING", "WAITING_PARTS", "IN_REPAIR", "COMPLETED", "DELIVERED")
                                    val remoteStageIndex = stages.indexOf(remoteStatus.uppercase())
                                    val localStageIndex = stages.indexOf(localStatus.uppercase())
                                    if (remoteStageIndex > localStageIndex && localStageIndex >= 0) {
                                        dataMap["status"] = remoteStatus
                                    }
                                }
                                "Product" -> {
                                    // Controlled merge: If remote was updated newer, preserve non-empty remote descriptions or attributes
                                    if (remoteUpdated > localUpdated) {
                                        val remoteBrand = snapshot.getString("brand")
                                        if (!remoteBrand.isNullOrBlank() && (dataMap["brand"]?.toString().isNullOrBlank())) {
                                            dataMap["brand"] = remoteBrand
                                        }
                                        val remoteStorage = snapshot.getString("storage")
                                        if (!remoteStorage.isNullOrBlank() && (dataMap["storage"]?.toString().isNullOrBlank())) {
                                            dataMap["storage"] = remoteStorage
                                        }
                                        val remoteBarcode = snapshot.getString("barcode")
                                        if (!remoteBarcode.isNullOrBlank() && (dataMap["barcode"]?.toString().isNullOrBlank())) {
                                            dataMap["barcode"] = remoteBarcode
                                        }
                                    }
                                }
                                "Customer" -> {
                                    // Merge non-empty fields
                                    val remotePhone = snapshot.getString("phone")
                                    if (!remotePhone.isNullOrBlank() && dataMap["phone"]?.toString().isNullOrBlank()) {
                                        dataMap["phone"] = remotePhone
                                    }
                                    val remoteAddress = snapshot.getString("address")
                                    if (!remoteAddress.isNullOrBlank() && dataMap["address"]?.toString().isNullOrBlank()) {
                                        dataMap["address"] = remoteAddress
                                    }
                                }
                            }
                        }
                        tx.set(docRef, dataMap, SetOptions.merge())
                    }.await()

                    // Mark operation COMPLETED in Room Outbox
                    outboxDao.updateStatus(op.eventId, OutboxOperation.STATUS_COMPLETED, null)
                    SyncPreferences.incrementUploadedCount(applicationContext, 1)
                    Log.d(TAG, "Successfully synced outbox event: ${op.eventId} -> shops/${op.shopId}/$collectionName/${op.entityId}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to upload outbox event: ${op.eventId}", e)
                    outboxDao.incrementRetry(op.eventId, e.localizedMessage ?: "Sync error")
                    anyFailure = true
                }
            }

            // 2. DOWNLOAD PHASE: Inbound Synchronization from Cloud Firestore to Room
            try {
                val downloadedCount = InboundSyncEngine.syncDown(applicationContext, db, shopId)
                Log.d(TAG, "Inbound sync completed. $downloadedCount records downloaded.")
            } catch (e: Exception) {
                Log.e(TAG, "Inbound sync error", e)
            }

            val cutoff = System.currentTimeMillis() - (7L * 24 * 60 * 60 * 1000L)
            runCatching { outboxDao.deleteOldCompleted(cutoff) }
        } else {
            // Firestore not ready or offline
            for (op in pendingOperations) {
                outboxDao.updateStatus(op.eventId, OutboxOperation.STATUS_PENDING, "Firestore client unavailable")
            }
            anyFailure = true
        }

        return if (anyFailure) Result.retry() else Result.success()
    }

    private fun convertJsonValue(value: Any?): Any? {
        return when (value) {
            null, JSONObject.NULL -> null
            is JSONObject -> {
                val map = mutableMapOf<String, Any?>()
                val keys = value.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = convertJsonValue(value.get(k))
                }
                map
            }
            is org.json.JSONArray -> {
                val list = mutableListOf<Any?>()
                for (i in 0 until value.length()) {
                    list.add(convertJsonValue(value.get(i)))
                }
                list
            }
            else -> value
        }
    }
}
