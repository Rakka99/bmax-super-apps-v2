package com.example.data.repository

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.local.AppDatabase
import com.example.data.local.entity.FieldVisitEntity
import com.example.data.local.entity.PdilEntity
import com.example.data.local.entity.SyncQueueEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.TimeUnit

class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val db = AppDatabase.getInstance(applicationContext)
        val syncDao = db.syncDao()
        val repository = SupabaseRepository()
        var transientFailure = false
        var processed = 0
        var batches = 0
        var lastBatchSize = 0

        // Kuras semua batch yang berhasil, bukan hanya 25 item pertama. Sebelumnya sisa antrean
        // menunggu enqueue berikutnya/aplikasi dibuka ulang meski worker selesai sukses.
        while (batches < MAX_BATCHES_PER_RUN) {
            val pending = syncDao.getPending(BATCH_SIZE)
            if (pending.isEmpty()) break
            lastBatchSize = pending.size
            batches++
            for (item in pending) {
            try {
                val payload = Json.parseToJsonElement(item.payload).jsonObject
                val result: kotlin.Result<Unit> = when (item.entityType) {
                    "VISIT" -> repository.syncFieldVisit(FieldVisitEntity(
                        visitId = item.entityId,
                        customerId = payload.getValue("customerId").toString().trim('"'),
                        customerName = payload.getValue("customerName").toString().trim('"'),
                        address = payload.getValue("address").toString().trim('"'),
                        billerId = payload.getValue("billerId").toString().trim('"'),
                        billerName = payload.getValue("billerName").toString().trim('"'),
                        timestamp = payload.getValue("timestamp").toString().trim('"'),
                        status = payload.getValue("status").toString().trim('"'),
                        notes = payload.getValue("notes").toString().trim('"'),
                        latitude = payload.getValue("latitude").toString().toDouble(),
                        longitude = payload.getValue("longitude").toString().toDouble()
                    ), payload.getValue("serverCustomerId").toString().trim('"'))
                    "PDIL" -> repository.syncPdil(PdilEntity(
                        pdilId = item.entityId,
                        customerId = payload.getValue("customerId").toString().trim('"'),
                        customerName = payload.getValue("customerName").toString().trim('"'),
                        address = payload.getValue("address").toString().trim('"'),
                        meterNumber = payload.getValue("meterNumber").toString().trim('"'),
                        tariff = payload.getValue("tariff").toString().trim('"'),
                        power = payload.getValue("power").toString().trim('"'),
                        billerId = payload.getValue("billerId").toString().trim('"'),
                        billerName = payload.getValue("billerName").toString().trim('"'),
                        status = "SUBMITTED",
                        updatedAt = payload.getValue("updatedAt").toString().trim('"'),
                        notes = payload.getValue("notes").toString().trim('"'),
                        latitude = payload.getValue("latitude").toString().toDouble(),
                        longitude = payload.getValue("longitude").toString().toDouble()
                    ), payload.getValue("serverCustomerId").toString().trim('"'))
                    "INVOICE_PRINT" -> repository.logInvoicePrint(payload)
                    else -> kotlin.Result.failure(IllegalArgumentException("Unsupported sync type: ${item.entityType}"))
                }
                if (result.isSuccess) syncDao.markSynced(item.id) else {
                    syncDao.markFailed(item.id, "FAILED", result.exceptionOrNull()?.message)
                    android.util.Log.e("BMAX-SYNC-QUEUE", "Sync gagal ${item.entityType}/${item.entityId}: ${result.exceptionOrNull()?.javaClass?.simpleName}: ${result.exceptionOrNull()?.message}")
                    transientFailure = true
                }
            } catch (e: Exception) {
                syncDao.markFailed(item.id, "FAILED", e.message)
                android.util.Log.e("BMAX-SYNC-QUEUE", "Sync exception ${item.entityType}/${item.entityId}: ${e.javaClass.simpleName}: ${e.message}")
                transientFailure = true
            }
                processed++
            }
            // Jangan mengulang item yang baru gagal dalam run yang sama; biarkan backoff WorkManager
            // menanganinya. Bila batch sukses penuh, lanjut ke batch berikutnya.
            if (transientFailure || pending.size < BATCH_SIZE) break
        }
        android.util.Log.d(
            "BMAX-SYNC-QUEUE",
            "batch selesai: processed=$processed batches=$batches transientFailure=$transientFailure"
        )
        val queueMayRemain = !transientFailure &&
            lastBatchSize == BATCH_SIZE && batches >= MAX_BATCHES_PER_RUN
        return if (transientFailure || queueMayRemain) Result.retry() else Result.success()
    }

    companion object {
        private const val BATCH_SIZE = 25
        private const val MAX_BATCHES_PER_RUN = 80

        fun enqueue(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("bmax-offline-sync", ExistingWorkPolicy.KEEP, request)
        }
    }
}
