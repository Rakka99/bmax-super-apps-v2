package com.example.data.local.dao

import androidx.room.*
import com.example.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomerDao {
    @Query("SELECT * FROM customers ORDER BY name ASC")
    fun getAllCustomers(): Flow<List<CustomerEntity>>

    @Query("SELECT * FROM customers ORDER BY name ASC")
    suspend fun getAllCustomersList(): List<CustomerEntity>

    /** ID ringan untuk observer; baris lengkap dimuat bertahap agar tidak melebihi CursorWindow. */
    @Query("SELECT id FROM customers ORDER BY name ASC")
    fun getCustomerIdsFlow(): Flow<List<String>>

    @Query("SELECT id FROM customers ORDER BY name ASC")
    suspend fun getCustomerIds(): List<String>

    @Query("SELECT * FROM customers WHERE id IN (:ids)")
    suspend fun getCustomersByIds(ids: List<String>): List<CustomerEntity>

    /** Feed inquiry menerima UUID `customers.id` maupun IDPEL; baca hanya baris yang terkait. */
    @Query("SELECT * FROM customers WHERE id IN (:ids) OR serverId IN (:ids)")
    suspend fun getCustomersByIdsOrServerIds(ids: List<String>): List<CustomerEntity>

    @Query("SELECT * FROM customers ORDER BY name ASC LIMIT 1")
    suspend fun getFirstCustomer(): CustomerEntity?

    /** Fallback periode offline tanpa membaca seluruh kolom pelanggan ke satu cursor. */
    @Query("SELECT DISTINCT billPeriod FROM customers WHERE (:billerId = '' OR lower(trim(billerId)) = lower(trim(:billerId)))")
    suspend fun getBillPeriodsForBiller(billerId: String): List<String>

    @Query("SELECT * FROM customers WHERE id = :id OR serverId = :id LIMIT 1")
    suspend fun getCustomerById(id: String): CustomerEntity?

    @Query("SELECT * FROM customers WHERE id = :id OR serverId = :id LIMIT 1")
    fun getCustomerByIdFlow(id: String): Flow<CustomerEntity?>

    @Query("SELECT * FROM customers WHERE category = :category ORDER BY name ASC")
    fun getCustomersByCategory(category: String): Flow<List<CustomerEntity>>

    @Query("SELECT * FROM customers WHERE isPaid = :isPaid ORDER BY name ASC")
    fun getCustomersByPaidStatus(isPaid: Boolean): Flow<List<CustomerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(customers: List<CustomerEntity>)

    @Query("DELETE FROM customers WHERE lower(trim(billerId)) = lower(trim(:billerId))")
    suspend fun deleteByBillerId(billerId: String)

    /** Baris yang punya foto rumah tersimpan — dipakai untuk mempertahankan foto saat sinkronisasi. */
    @Query("SELECT * FROM customers WHERE housePhotoPath IS NOT NULL AND housePhotoPath != ''")
    suspend fun getCustomersWithHousePhoto(): List<CustomerEntity>

    /** Simpan/bersihkan jalur foto rumah satu pelanggan (null = hapus referensi). */
    @Query("UPDATE customers SET housePhotoPath = :path WHERE id = :id")
    suspend fun updateHousePhotoPath(id: String, path: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(customer: CustomerEntity)

    @Update
    suspend fun update(customer: CustomerEntity)

    @Query("UPDATE customers SET isPaid = 1 WHERE id = :customerId")
    suspend fun markAsPaid(customerId: String)

    /**
     * Simpan Stand Meter yang baru diresolusi server (audit VALID, IDPEL + periode sama)
     * ke cache pelanggan, supaya layar detail, preview, dan CETAK memakai nilai yang sama.
     * Kolom informasi meter — tidak menyentuh nominal/status/kategori.
     */
    @Query("UPDATE customers SET standMeter = :standMeter WHERE id = :id")
    suspend fun updateStandMeter(id: String, standMeter: String?)

    @Query("SELECT COUNT(*) FROM customers")
    suspend fun getCustomerCount(): Int

    /**
     * Menyelaraskan status lunas baris CACHE dengan `billings.status` begitu perubahan status tiba
     * lewat Realtime. Hanya memakai kolom yang sudah ada; tidak ada perubahan skema.
     */
    @Query("UPDATE customers SET isPaid = :isPaid WHERE serverId = :customerId OR id = :customerId")
    suspend fun updatePaidStatusByCustomer(customerId: String, isPaid: Boolean): Int
}

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payments ORDER BY paymentDate DESC")
    fun getAllPayments(): Flow<List<PaymentEntity>>

    /** ADMIN PANEL: snapshot pembayaran untuk agregasi monitoring. */
    @Query("SELECT * FROM payments ORDER BY paymentDate DESC")
    suspend fun getAllPaymentsList(): List<PaymentEntity>

    @Query("SELECT * FROM payments WHERE transactionId = :transactionId LIMIT 1")
    suspend fun getPaymentById(transactionId: String): PaymentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(payment: PaymentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(payments: List<PaymentEntity>)
}

@Dao
interface FieldVisitDao {
    @Query("SELECT * FROM field_visits ORDER BY timestamp DESC")
    fun getAllVisits(): Flow<List<FieldVisitEntity>>

    @Query("SELECT * FROM field_visits ORDER BY timestamp DESC")
    suspend fun getAllVisitsList(): List<FieldVisitEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(visit: FieldVisitEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(visits: List<FieldVisitEntity>)
}

@Dao
interface PdilDao {
    @Query("SELECT * FROM pdil_records ORDER BY updatedAt DESC")
    fun getAllPdil(): Flow<List<PdilEntity>>

    @Query("SELECT * FROM pdil_records ORDER BY updatedAt DESC")
    suspend fun getAllPdilList(): List<PdilEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(pdil: PdilEntity)

    @Update
    suspend fun update(pdil: PdilEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(pdilList: List<PdilEntity>)
}

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_queue ORDER BY timestamp DESC")
    fun getAllSyncItems(): Flow<List<SyncQueueEntity>>

    /** ADMIN PANEL: snapshot seluruh antrean untuk dashboard sinkronisasi. */
    @Query("SELECT * FROM sync_queue ORDER BY timestamp DESC")
    suspend fun getAllSyncItemsList(): List<SyncQueueEntity>

    @Query("SELECT * FROM sync_queue WHERE status IN ('PENDING','FAILED') ORDER BY timestamp ASC LIMIT :limit")
    suspend fun getPending(limit: Int): List<SyncQueueEntity>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status = 'PENDING' OR status = 'FAILED'")
    fun getPendingCountFlow(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SyncQueueEntity)

    @Query("UPDATE sync_queue SET status = 'SYNCED', lastError = NULL WHERE id = :id")
    suspend fun markSynced(id: Long)

    @Query("UPDATE sync_queue SET status = :status, retryCount = retryCount + 1, lastError = :error WHERE id = :id")
    suspend fun markFailed(id: Long, status: String, error: String?)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM user_notifications ORDER BY createdAt DESC")
    fun getAll(): Flow<List<NotificationEntity>>
    @Query("SELECT * FROM user_notifications WHERE readAt IS NULL ORDER BY createdAt DESC")
    fun getUnread(): Flow<List<NotificationEntity>>
    @Query("SELECT COUNT(*) FROM user_notifications WHERE readAt IS NULL")
    fun getUnreadCount(): Flow<Int>
    @Query("SELECT * FROM user_notifications WHERE type = 'BROADCAST' ORDER BY createdAt DESC LIMIT :limit")
    fun getBroadcasts(limit: Int = 200): Flow<List<NotificationEntity>>
    @Query("SELECT COUNT(*) FROM user_notifications WHERE readAt IS NULL AND type = 'BROADCAST'")
    fun getUnreadBroadcastCount(): Flow<Int>
    @Query("SELECT id FROM user_notifications WHERE type = 'BROADCAST'")
    suspend fun getBroadcastIds(): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<NotificationEntity>)
    @Query("UPDATE user_notifications SET readAt = :readAt WHERE id = :id")
    suspend fun markRead(id: String, readAt: String)
    @Query("DELETE FROM user_notifications")
    suspend fun clearAll()
}
