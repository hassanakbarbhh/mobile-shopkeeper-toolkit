package com.shopkeeper.mobileshop.data.db.dao

import androidx.room.*
import com.shopkeeper.mobileshop.data.db.entity.Repair
import kotlinx.coroutines.flow.Flow

@Dao
interface RepairDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(repair: Repair): Long
    @Update suspend fun update(repair: Repair)
    @Delete suspend fun delete(repair: Repair)
    @Query("DELETE FROM repairs") suspend fun deleteAllRepairs()
    @Query("SELECT COUNT(*) FROM repairs WHERE isDeleted = 1") suspend fun deleteDummyRepairs(): Int

    @Query("SELECT * FROM repairs WHERE isDeleted = 0 ORDER BY receivedDate DESC")
    fun getAllRepairs(): Flow<List<Repair>>

    @Query("SELECT * FROM repairs WHERE isDeleted = 0 ORDER BY receivedDate DESC")
    suspend fun getAllRepairsList(): List<Repair>

    @Query("SELECT * FROM repairs WHERE id = :id AND isDeleted = 0")
    suspend fun getRepairById(id: Long): Repair?

    @Query("SELECT * FROM repairs WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getRepairByCloudId(cloudId: String): Repair?

    @Query("SELECT * FROM repairs WHERE imei = :imei AND isDeleted = 0 ORDER BY receivedDate DESC")
    suspend fun byImei(imei: String): List<Repair>

    @Query("SELECT * FROM repairs WHERE isDeleted = 0 AND status NOT IN ('DELIVERED', 'CANCELLED') ORDER BY receivedDate DESC")
    fun getActiveRepairs(): Flow<List<Repair>>

    @Query("SELECT * FROM repairs WHERE isDeleted = 0 AND status = :status ORDER BY receivedDate DESC")
    fun getRepairsByStatus(status: String): Flow<List<Repair>>

    @Query("SELECT COUNT(*) FROM repairs WHERE isDeleted = 0 AND status NOT IN ('DELIVERED', 'CANCELLED')")
    fun getActiveRepairCount(): Flow<Int>

    @Query("SELECT SUM(actualCost) FROM repairs WHERE isDeleted = 0 AND status IN ('COMPLETED', 'DELIVERED') AND receivedDate BETWEEN :startDate AND :endDate")
    fun getRepairRevenue(startDate: Long, endDate: Long): Flow<Double?>
}
