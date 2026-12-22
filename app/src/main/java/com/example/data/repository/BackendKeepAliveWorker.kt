package com.example.data.repository

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.service.InquiryForegroundService
import java.util.concurrent.TimeUnit

/**
 * Jaring pengaman keep-online di latar belakang (WorkManager, periodik 15 menit).
 *
 * Foreground service "Inquiry Realtime" sudah menjaga koneksi tiap 60 detik selama proses
 * aplikasi hidup — tetapi beberapa OEM/Doze membekukan proses sehingga loop service ikut berhenti.
 * Worker ini menutup celahnya: bila ping backend gagal, sesi dipulihkan, JWT disegarkan, dan
 * foreground service dihidupkan kembali — semua READ-ONLY (ping membaca satu baris `billings`
 * sesuai RLS; tidak ada penulisan database, tidak ada perubahan formula tagihan).
 *
 * Interval mematuhi batas WorkManager modern (>15 menit) sehingga tidak perlu inti/eksak —
 * hemat baterai dan aman terhadap App Standby. Saat Mode Offline aktif (pilihan pengguna),
 * seluruh pekerjaan dilewati agar pilihan itu tetap dihormati.
 */
class BackendKeepAliveWorker(appContext: Context, workerParams: WorkerParameters) :
    CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val repository = InquiryForegroundService.getOrCreateRepository(applicationContext)
        if (repository.isOfflineModeEnabled()) return Result.success()
        // ensureOnlineSession: ping -> (bila gagal) pulihkan sesi + segarkan JWT + subscribe
        // ulang Realtime. Hasilnya juga memperbarui indikator online untuk dashboard.
        repository.ensureOnlineSession()
        // Fallback broadcast: bila Realtime sempat beku, sinkronisasi notifikasi mendeteksi
        // pesan BROADCAST baru dan menerbitkan notifikasi Android. Pesan lama tidak diulang
        // karena id-nya sudah tersimpan di Room (lihat refreshNotificationsFromBackend).
        runCatching { repository.refreshNotificationsFromBackend() }
        // Pastikan service latar belakang tetap menyala (no-op bila sudah hidup).
        InquiryForegroundService.start(applicationContext)
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "bmax-backend-keep-alive"

        /** Jadwalkan sekali per pemasangan; aman dipanggil ulang (KEEP tidak mengganti jadwal). */
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<BackendKeepAliveWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
