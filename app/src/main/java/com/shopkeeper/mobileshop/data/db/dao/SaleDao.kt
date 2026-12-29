package com.shopkeeper.mobileshop.data.db.dao

import androidx.room.*
import com.shopkeeper.mobileshop.data.db.entity.Sale
import com.shopkeeper.mobileshop.data.db.entity.SaleItem
import kotlinx.coroutines.flow.Flow

@Dao
interface SaleDao {
    @Query("SELECT * FROM sale_items")
    suspend fun getAllSaleItemsList(): List<SaleItem>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertSale(sale: Sale): Long
    @Update suspend fun update(sale: Sale)
    @Delete suspend fun delete(sale: Sale)
    @Query("DELETE FROM sales WHERE id = :saleId") suspend fun deleteSaleById(saleId: Long)
    @Query("DELETE FROM sale_items WHERE saleId = :saleId") suspend fun deleteSaleItems(saleId: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertSaleItems(items: List<SaleItem>)

    @Query("SELECT * FROM sales WHERE isDeleted = 0 ORDER BY saleDate DESC")
    fun getAllSales(): Flow<List<Sale>>

    @Query("SELECT * FROM sales WHERE isDeleted = 0 ORDER BY saleDate DESC")
    suspend fun getAllSalesList(): List<Sale>

    @Query("SELECT * FROM sales WHERE isDeleted = 0 AND sellerId = :sellerId ORDER BY saleDate DESC")
    fun getSalesBySeller(sellerId: Long): Flow<List<Sale>>

    @Query("SELECT SUM(finalAmount) FROM sales WHERE isDeleted = 0 AND sellerId = :sellerId")
    fun getTotalSalesBySeller(sellerId: Long): Flow<Double?>

    @Query("SELECT COUNT(*) FROM sales WHERE isDeleted = 0 AND sellerId = :sellerId")
    fun getSalesCountBySeller(sellerId: Long): Flow<Int>

    @Query("SELECT * FROM sales WHERE id = :id AND isDeleted = 0")
    suspend fun getSaleById(id: Long): Sale?

    @Query("SELECT * FROM sales WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getSaleByCloudId(cloudId: String): Sale?

    @Query("SELECT * FROM sale_items WHERE saleId = :saleId")
    suspend fun getSaleItems(saleId: Long): List<SaleItem>

    @Query("SELECT * FROM sale_items WHERE productId = :productId")
    suspend fun getSaleItemsByProductId(productId: Long): List<SaleItem>

    @Query("SELECT * FROM sale_items WHERE imei = :imei")
    suspend fun saleItemsByImei(imei: String): List<SaleItem>

    @Query("SELECT * FROM sales WHERE isDeleted = 0 AND saleDate BETWEEN :startDate AND :endDate ORDER BY saleDate DESC")
    fun getSalesByDateRange(startDate: Long, endDate: Long): Flow<List<Sale>>

    @Query("SELECT SUM(finalAmount) FROM sales WHERE isDeleted = 0 AND saleDate BETWEEN :startDate AND :endDate")
    fun getTotalSalesAmount(startDate: Long, endDate: Long): Flow<Double?>

    @Query("SELECT COUNT(*) FROM sales WHERE isDeleted = 0 AND saleDate BETWEEN :startDate AND :endDate")
    fun getTotalSalesCount(startDate: Long, endDate: Long): Flow<Int>

    @Query("SELECT * FROM sales WHERE isDeleted = 0 AND customerName LIKE :query ORDER BY saleDate DESC")
    fun searchSales(query: String): Flow<List<Sale>>

    @Query("SELECT * FROM sales WHERE isDeleted = 0 AND paymentStatus != 'PAID' ORDER BY saleDate DESC")
    fun getDueSales(): Flow<List<Sale>>

    @Query("SELECT COALESCE(SUM(finalAmount - COALESCE((SELECT SUM(CASE WHEN p.paymentType = 'REFUND' THEN -p.amount ELSE p.amount END) FROM payments p WHERE p.saleId = sales.id AND p.isDeleted = 0), 0.0)), 0.0) FROM sales WHERE isDeleted = 0 AND paymentStatus IN ('PENDING', 'PARTIAL')")
    fun getTotalPendingAmount(): Flow<Double?>

    @Query("SELECT * FROM sales WHERE isDeleted = 0 AND (paymentStatus = 'PENDING' OR paymentStatus = 'PARTIAL')")
    suspend fun getPendingSales(): List<Sale>
}
