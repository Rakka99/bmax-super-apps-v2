package com.example.data.repository

import android.content.Context

/**
 * Persists the user's biometric quick-unlock preference. Uses SharedPreferences so
 * the Room schema stays untouched. No credential material is stored here — the
 * biometric flow only gates an ALREADY-authenticated Supabase session.
 */
object BiometricEnabledStore {
    private const val PREFS = "bmax_biometric_prefs"
    private const val KEY = "biometric_enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, enabled)
            .apply()
    }
}
