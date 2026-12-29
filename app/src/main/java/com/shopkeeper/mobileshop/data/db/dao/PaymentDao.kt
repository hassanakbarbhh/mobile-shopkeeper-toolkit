package com.shopkeeper.mobileshop.data.db.dao

import androidx.room.*
import com.shopkeeper.mobileshop.data.db.entity.Payment
import kotlinx.coroutines.flow.Flow

@Dao
interface PaymentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(payment: Payment): Long
    @Update suspend fun update(payment: Payment)

    @Query("SELECT * FROM payments WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getByCloudId(cloudId: String): Payment?

    @Query("SELECT * FROM payments WHERE isDeleted = 0 ORDER BY paymentDate DESC")
    fun getAllPayments(): Flow<List<Payment>>

    @Query("SELECT * FROM payments WHERE saleId = :saleId AND isDeleted = 0")
    suspend fun getPaymentsForSale(saleId: Long): List<Payment>

    @Query("SELECT SUM(CASE WHEN paymentType = 'REFUND' THEN -amount ELSE amount END) FROM payments WHERE saleId = :saleId AND isDeleted = 0")
    suspend fun receivedForSale(saleId: Long): Double?

    @Query("SELECT SUM(CASE WHEN paymentType = 'REFUND' THEN -amount ELSE amount END) FROM payments WHERE isDeleted = 0 AND paymentDate BETWEEN :start AND :end")
    fun sumInRange(start: Long, end: Long): Flow<Double?>
}
