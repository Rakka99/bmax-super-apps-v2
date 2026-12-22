package com.example.data.repository

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.ExistingPeriodicWorkPolicy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class OperationalDataSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            Log.d("BMAX][SYNC", "OperationalDataSyncWorker started")
            val repository = SupabaseRepository()
            
            // 1. Check authenticated session
            val roleResult = repository.fetchCurrentUserContext()
            if (roleResult.isFailure) {
                Log.d("BMAX][SYNC", "No active session or role, skipping sync")
                return Result.success()
            }

            // 2. Fetch server data - example just calling refreshMasterCustomers 
            // and mergeBillingMaster to make sure offline cache is updated
            // Note: Since this is polling, we only call lightweight endpoints or page endpoints
            // if needed. The actual UI handles its own caching.
            repository.refreshMasterCustomers()
            // We could fetch dashboard stats and ranking if needed to cache them,
            // but the repository layer should handle Room DB saving.
            
            Log.d("BMAX][SYNC", "OperationalDataSyncWorker completed successfully")
            Result.success()
        } catch (e: CancellationException) {
            Log.w("BMAX][SYNC", "OperationalDataSyncWorker cancelled")
            throw e
        } catch (e: Exception) {
            Log.e("BMAX][SYNC", "OperationalDataSyncWorker failed", e)
            // Retry with backoff if network failed
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<OperationalDataSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "bmax-operational-sync",
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
