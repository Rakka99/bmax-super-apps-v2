package com.example.util

import android.content.Context
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException

object AppErrorHandler {
    fun handleError(context: Context, tag: String, e: Throwable, showToast: Boolean = false) {
        if (e is CancellationException) {
            // Do not swallow coroutine cancellations
            throw e
        }
        
        Log.e(tag, "Error occurred: ${e.message}", e)
        
        if (showToast) {
            val msg = e.localizedMessage ?: "Terjadi kesalahan sistem"
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
        
        // Potential crashlytics logging here
    }
}
