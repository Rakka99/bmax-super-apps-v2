package com.example.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat

/**
 * Alasan aplikasi Biller tidak boleh dibuka. Urutan pemeriksaan:
 * izin presisi → izin latar belakang → GPS sistem.
 */
enum class BillerGpsBlock {
    PERMISSION,
    BACKGROUND,
    LOCATION_OFF
}

/**
 * Sumber kebenaran tunggal untuk gate GPS Biller. Dipakai UI (BillerGpsGate) dan
 * service latar belakang supaya aturan yang sama tidak pernah berbeda.
 */
object BillerGpsState {

    fun hasFineLocation(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Android 10 (Q) memperkenalkan izin latar belakang terpisah. Di bawah Q izin
     * lokasi saat digunakan otomatis berlaku di latar belakang.
     */
    fun hasBackgroundLocation(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

    fun isLocationEnabled(context: Context): Boolean {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return LocationManagerCompat.isLocationEnabled(manager)
    }

    /** Null berarti semua syarat terpenuhi. */
    fun blockReason(context: Context): BillerGpsBlock? = when {
        !hasFineLocation(context) -> BillerGpsBlock.PERMISSION
        !hasBackgroundLocation(context) -> BillerGpsBlock.BACKGROUND
        !isLocationEnabled(context) -> BillerGpsBlock.LOCATION_OFF
        else -> null
    }
}
