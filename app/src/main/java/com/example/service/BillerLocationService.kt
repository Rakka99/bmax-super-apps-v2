package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.BuildConfig
import com.example.R
import com.example.data.repository.BmaxRepository
import com.example.data.repository.UserRole
import com.example.location.BillerGpsState
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Service lokasi Biller "always-on".
 *
 * - Berjalan sebagai foreground service tipe `location` dengan notifikasi persisten.
 * - Hanya aktif untuk role BILLER dan hanya bila izin presisi + latar belakang + GPS
 *   sistem terpenuhi (gate yang sama dengan UI).
 * - Mengirim heartbeat posisi ke `upsert_biller_live_location_v2` setiap ±60 detik
 *   (min 30 detik, max delay 2 menit). Kegagalan jaringan diabaikan; percobaan
 *   berikutnya mengikuti jadwal lokasi.
 * - Tidak menulis tabel bisnis dan tidak menampilkan UI.
 */
class BillerLocationService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository: BmaxRepository by lazy {
        InquiryForegroundService.getOrCreateRepository(applicationContext)
    }

    private lateinit var fused: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    private var publishJob: Job? = null

    private var lastLat = Double.NaN
    private var lastLng = Double.NaN
    private var lastPublishedAtMs = 0L

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannel(this)
        startForegroundCompat()
        fused = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasRequiredPermissions()) {
            Log.w(TAG, "Izin lokasi belum lengkap; service berhenti")
            stopSelf()
            return START_NOT_STICKY
        }

        // Pulihkan sesi/profil bila proses dibunuh OS lalu service di-restart.
        // Tidak menyentuh UI: hanya dijalankan saat currentUser masih kosong.
        scope.launch {
            runCatching { repository.ensureBackgroundSession() }
                .onFailure { Log.w(TAG, "Sesi latar belakang belum siap: ${it.javaClass.simpleName}") }
        }

        startLocationUpdates()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        stopLocationUpdates()
        publishJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun hasRequiredPermissions(): Boolean =
        BillerGpsState.hasFineLocation(this) &&
            BillerGpsState.hasBackgroundLocation(this) &&
            BillerGpsState.isLocationEnabled(this)

    private fun startLocationUpdates() {
        if (locationCallback != null) return

        val request = LocationRequest.Builder(
            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            UPDATE_INTERVAL_MS
        )
            .setMinUpdateIntervalMillis(MIN_UPDATE_INTERVAL_MS)
            .setMaxUpdateDelayMillis(MAX_UPDATE_DELAY_MS)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                publishJob?.cancel()
                publishJob = scope.launch { publish(location) }
            }
        }

        try {
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
            locationCallback = callback
        } catch (e: SecurityException) {
            Log.w(TAG, "Izin lokasi dicabut saat service berjalan; berhenti")
            stopSelf()
        } catch (e: Exception) {
            Log.w(TAG, "Gagal meminta pembaruan lokasi: ${e.javaClass.simpleName}")
            stopSelf()
        }
    }

    private fun stopLocationUpdates() {
        val callback = locationCallback ?: return
        locationCallback = null
        runCatching { fused.removeLocationUpdates(callback) }
    }

    private suspend fun publish(location: Location) {
        if (!BillerGpsState.hasFineLocation(this) ||
            !BillerGpsState.hasBackgroundLocation(this) ||
            !BillerGpsState.isLocationEnabled(this)
        ) {
            Log.w(TAG, "Syarat GPS tidak lagi terpenuhi; service berhenti")
            stopSelf()
            return
        }

        if (repository.currentUser.value.id.isBlank()) {
            runCatching { repository.ensureBackgroundSession() }
        }
        if (repository.currentUser.value.role != UserRole.BILLER ||
            repository.currentUser.value.id.isBlank()
        ) {
            return
        }

        val now = System.currentTimeMillis()
        // Posisi identik dalam jendela singkat tidak perlu dikirim ulang.
        if (location.latitude == lastLat &&
            location.longitude == lastLng &&
            now - lastPublishedAtMs < DUPLICATE_WINDOW_MS
        ) {
            return
        }

        val battery = batteryState()
        val result = repository.publishBillerLiveLocationV2(
            lat = location.latitude,
            lng = location.longitude,
            accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
            provider = location.provider,
            isMocked = isMockLocation(location),
            batteryPct = battery.first,
            isCharging = battery.second,
            speedMps = if (location.hasSpeed()) location.speed.toDouble() else null,
            headingDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            appVersion = BuildConfig.VERSION_NAME,
            backgroundGranted = BillerGpsState.hasBackgroundLocation(this),
            recordedAt = Instant.ofEpochMilli(location.time).toString()
        )

        if (result.isSuccess) {
            lastLat = location.latitude
            lastLng = location.longitude
            lastPublishedAtMs = now
        } else {
            Log.w(TAG, "Heartbeat posisi gagal: ${result.exceptionOrNull()?.javaClass?.simpleName}")
        }
    }

    private fun batteryState(): Pair<Int?, Boolean?> {
        val manager = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            ?: return null to null
        val percent = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 }
        return percent to manager.isCharging
    }

    @Suppress("DEPRECATION")
    private fun isMockLocation(location: Location): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            location.isMock
        } else {
            location.isFromMockProvider
        }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = runCatching {
            val intent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            intent?.let {
                PendingIntent.getActivity(
                    this,
                    NOTIF_ID + 1,
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
        }.getOrNull()

        val text = "Aplikasi sedang memperbarui lokasi. Jangan matikan GPS."
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pln_logo_vector)
            .setContentTitle("BMAX • Lokasi Aktif")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (openApp != null) {
            builder.setContentIntent(openApp)
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "BMAX-GPS"
        // Channel v2: teks/deskripsi netral. Channel v1 (deskripsi "backoffice") dihapus
        // di ensureChannel() agar tidak tersisa di pengaturan notifikasi perangkat.
        const val CHANNEL_ID = "bmax_biller_location_v2"
        const val LEGACY_CHANNEL_ID = "bmax_biller_location_v1"
        const val CHANNEL_NAME = "Lokasi Biller"
        const val NOTIF_ID = 4343

        private const val UPDATE_INTERVAL_MS = 60_000L
        private const val MIN_UPDATE_INTERVAL_MS = 30_000L
        private const val MAX_UPDATE_DELAY_MS = 120_000L
        private const val DUPLICATE_WINDOW_MS = 20_000L

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, BillerLocationService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BillerLocationService::class.java))
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
                manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            }
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga pembaruan lokasi aplikasi tetap berjalan."
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }
}
