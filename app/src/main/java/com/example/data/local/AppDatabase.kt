package com.example.data.local

import android.content.Context
import com.example.BuildConfig
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.dao.*
import com.example.data.local.entity.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        CustomerEntity::class,
        PaymentEntity::class,
        FieldVisitEntity::class,
        PdilEntity::class,
        SyncQueueEntity::class,
        NotificationEntity::class
    ],
    version = 12,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun customerDao(): CustomerDao
    abstract fun paymentDao(): PaymentDao
    abstract fun fieldVisitDao(): FieldVisitDao
    abstract fun pdilDao(): PdilDao
    abstract fun syncDao(): SyncDao
    abstract fun notificationDao(): NotificationDao

    companion object {
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN payload TEXT NOT NULL DEFAULT '{}'" )
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN retryCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN lastError TEXT")
            }
        }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN serverId TEXT")
            }
        }

        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS user_notifications (id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL, message TEXT NOT NULL, entityType TEXT, entityId TEXT, readAt TEXT, createdAt TEXT NOT NULL)")
            }
        }

        private val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN gardu TEXT")
                db.execSQL("ALTER TABLE customers ADD COLUMN tiang TEXT")
                db.execSQL("ALTER TABLE customers ADD COLUMN rbm TEXT")
            }
        }

        // v6: kolom adminBankAmount (ADMIN PLN) pada cache customers. Nominal cache menjadi:
        // billAmount = RP TAG PLN, adminBankAmount = ADMIN PLN, penaltyAmount = DENDA.
        private val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN adminBankAmount INTEGER NOT NULL DEFAULT 0")
            }
        }

        // v7: kolom invoiceTotal — TOTAL KANONIK phase_63 (view invoice_billing_display) untuk
        // kategori IRISAN. 0 = bukan IRISAN / kanonik tak tersedia (fallback recompute RPTAG+denda).
        // Data existing di-tunggangi: baris IRISAN aktif diisi total_amount + denda tunggakan,
        // sehingga angka tampil benar SEKETIKA bahkan sebelum sinkronisasi berikutnya.
        private val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN invoiceTotal INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE customers SET invoiceTotal = billAmount + penaltyAmount " +
                    "WHERE UPPER(category) = 'IRISAN' " +
                    "AND invoiceTotal = 0 " +
                    "AND billAmount > 0 " +
                    "AND billPeriod LIKE '%,%'"
                )
            }
        }

        // v8: kolom housePhotoPath — jalur foto rumah lokal per pelanggan (menu Perbarui Foto).
        // Foto tersimpan di penyimpanan internal aplikasi; hanya jalurnya di-cache di sini.
        private val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN housePhotoPath TEXT")
            }
        }

        // v9: kolom standMeter — informasi meter hasil inquiry PituCode (bukan komponen
        // finansial; tidak menyentuh nominal/status/kategori). Baris lama tetap null sampai
        // sinkronisasi berikutnya, dan UI menampilkan "Belum tersedia" (spec §11/§13).
        private val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN standMeter TEXT")
                db.execSQL("ALTER TABLE payments ADD COLUMN standMeter TEXT")
            }
        }

        // v10: status nominal DENDA. 1 = kolom billings.penalty tersedia (0 berarti denda nol),
        // 0 = nominal tidak tersedia sehingga UI menampilkan "Belum tersedia" dan tidak
        // mengarang denda. Baris lama dianggap tersedia (data sudah tersinkron).
        private val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN penaltyKnown INTEGER NOT NULL DEFAULT 1")
            }
        }

        // v11: penanda pelanggan benar-benar punya tagihan periode aktif. Baris lama default 1
        // (dianggap punya tagihan) sampai sinkronisasi berikutnya menimpanya dengan nilai server;
        // tanpa penanda ini pelanggan "belum ditagih" salah dihitung sebagai Belum Lunas.
        private val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN hasBilling INTEGER NOT NULL DEFAULT 1")
            }
        }

        // v12: jumlah bulan cakupan billing IRISAN (2/3/4) agar label BL/TH
        // 3 bulan tampil OKT26/NOV26/DES26. Baris IRISAN lama diisi 2 (perilaku
        // lama); sinkronisasi berikutnya mengganti dengan nilai server.
        private val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE customers ADD COLUMN periodMonths INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE payments ADD COLUMN periodMonths INTEGER NOT NULL DEFAULT 1")
                db.execSQL("UPDATE customers SET periodMonths = 2 WHERE UPPER(category) = 'IRISAN'")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "bmax_database.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12).build()
                INSTANCE = instance
                instance
            }
        }
    }

}
