package com.shopkeeper.mobileshop.data.db.dao

import androidx.room.*
import com.shopkeeper.mobileshop.data.db.entity.Customer
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(customer: Customer): Long
    @Update suspend fun update(customer: Customer)
    @Delete suspend fun delete(customer: Customer)
    @Query("DELETE FROM customers") suspend fun deleteAllCustomers()
    @Query("SELECT COUNT(*) FROM customers WHERE isDeleted = 1") suspend fun deleteDummyCustomers(): Int

    @Query("SELECT * FROM customers WHERE isDeleted = 0 ORDER BY name ASC")
    fun getAllCustomers(): Flow<List<Customer>>

    @Query("SELECT * FROM customers WHERE isDeleted = 0 ORDER BY name ASC")
    suspend fun getAllCustomersList(): List<Customer>

    @Query("SELECT * FROM customers WHERE id = :id AND isDeleted = 0")
    suspend fun getCustomerById(id: Long): Customer?

    @Query("SELECT * FROM customers WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getByCloudId(cloudId: String): Customer?

    @Query("SELECT * FROM customers WHERE phone = :phone AND isDeleted = 0 LIMIT 1")
    suspend fun getByPhone(phone: String): Customer?

    @Query("SELECT * FROM customers WHERE isDeleted = 0 AND (name LIKE :query OR phone LIKE :query)")
    fun searchCustomers(query: String): Flow<List<Customer>>

    @Query("SELECT COUNT(*) FROM customers WHERE isDeleted = 0")
    fun getTotalCustomerCount(): Flow<Int>
}
