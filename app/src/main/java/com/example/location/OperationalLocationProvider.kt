package com.example.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.resume

/** Fresh device GPS for field operations. No UI/state styling is defined here. */
class OperationalLocationProvider(context: Context) {
    private val client = LocationServices.getFusedLocationProviderClient(context.applicationContext)

    @SuppressLint("MissingPermission")
    suspend fun getFreshLocation(timeoutMillis: Long = 10_000L): Location? {
        return try {
            val current = client.getCurrentLocation(
                Priority.PRIORITY_HIGH_ACCURACY,
                com.google.android.gms.tasks.CancellationTokenSource().token
            ).await()
            if (current != null) return current
            requestSingleUpdate(timeoutMillis)
        } catch (_: Exception) {
            requestSingleUpdate(timeoutMillis)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleUpdate(timeoutMillis: Long): Location? =
        suspendCancellableCoroutine { cont ->
            val request = LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY,
                1_000L
            ).setMaxUpdates(1).setWaitForAccurateLocation(true).build()
            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    client.removeLocationUpdates(this)
                    if (cont.isActive) cont.resume(result.lastLocation)
                }
            }
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            cont.invokeOnCancellation { client.removeLocationUpdates(callback) }
        }
}
