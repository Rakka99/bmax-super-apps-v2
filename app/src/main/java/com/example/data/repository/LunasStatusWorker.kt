package com.example.data.repository

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.service.InquiryForegroundService
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

/**
 * Worker periodik (WorkManager, ±15 menit) pengirim notifikasi status LUNAS meski aplikasi
 * ditutup/dibekukan OS.
 *
 * Sengaja TIDAK membuka jalur data baru: pekerjaannya persis loop foreground service yang
 * sudah ada ([InquiryForegroundService]) —
 *   1. [BmaxRepository.ensureOnlineSession]: pastikan sesi/JWT hidup agar RLS scope benar,
 *   2. [BmaxRepository.runBackgroundInquiry]: baca riwayat pembayaran cache + baris `billings`
 *      periode aktif (read-only, sesuai scope RLS) lalu MERGE ke feed hasil LUNAS.
 * Notifikasi hanya menyala untuk hasil yang benar-benar baru (mergePaidInquiryEvents →
 * recordPaidInquiry(sendNotification=…)): hasil lama tidak pernah dikirim ulang walau worker
 * berjalan berulang atau proses baru dibuat. Semua bacaan mengikuti RLS sesi; tidak ada
 * penulisan database dan tidak ada perubahan formula tagihan.
 *
 * Bila foreground service sedang hidup, pekerjaan ini efektif no-op (feed sudah segar dan
 * merge mengenali semua hasil yang pernah terlihat) — aman berjalan berdampingan.
 * Saat Mode Offline aktif (pilihan pengguna), worker melewati semuanya.
 */
class LunasStatusWorker(appContext: Context, workerParams: WorkerParameters) :
    CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val repository = InquiryForegroundService.getOrCreateRepository(applicationContext)
        if (repository.isOfflineModeEnabled()) return Result.success()
        android.util.Log.i("BMAX-LUNAS-WORKER", "siklus notifikasi LUNAS dimulai")
        // Batas waktu per langkah: panggilan jaringan yang menggantung tidak boleh membuat
        // siklus worker berjalan selamanya (WorkManager akan menganggap job masih hidup).
        runCatching { withTimeout(90_000L) { repository.ensureOnlineSession() } }
            .onFailure { android.util.Log.w("BMAX-LUNAS-WORKER", "ensureOnline gagal/timeout (${it.javaClass.simpleName})") }
        // Polling tetap dijalankan walau kanal Realtime tampak tersambung. Status "tersambung"
        // hanya berarti WebSocket hidup; kanal bisa berhenti mengirim event (mis. token/kanal
        // macet) sehingga tanpa polling feed LUNAS diam. Polling read-only ini yang menjadi
        // jaring pengaman; hasil yang sudah terlihat tidak dinotifikasi ulang.
        android.util.Log.i(
            "BMAX-LUNAS-WORKER",
            if (repository.realtimeStatusConnected.value) {
                "polling dijalankan meski kanal realtime tampak tersambung"
            } else {
                "polling dijalankan: kanal realtime belum tersambung"
            }
        )
        runCatching { withTimeout(120_000L) { repository.runBackgroundInquiry() } }
            .onFailure { android.util.Log.w("BMAX-LUNAS-WORKER", "inquiry latar belakang gagal/timeout (${it.javaClass.simpleName})") }
        android.util.Log.i("BMAX-LUNAS-WORKER", "siklus notifikasi LUNAS selesai")
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "bmax-lunas-status"

        /** Jadwalkan sekali per pemasangan; aman dipanggil ulang (KEEP tidak mengganti jadwal). */
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<LunasStatusWorker>(15, TimeUnit.MINUTES)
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
