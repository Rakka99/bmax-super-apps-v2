package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.example.data.repository.AppThemeMode

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class ThemeDataStore(private val context: Context) {
    private val THEME_MODE_KEY = stringPreferencesKey("theme_mode")

    val themeModeFlow: Flow<AppThemeMode> = context.dataStore.data.map { preferences ->
        // Default selaras dengan BmaxRepository (AppThemeMode.SYSTEM) —
        // themeModeFlow hanya dipakai sebagai utilitas persistensi; tidak ada konsumen aktif saat ini.
        val modeString = preferences[THEME_MODE_KEY] ?: AppThemeMode.SYSTEM.name
        try {
            AppThemeMode.valueOf(modeString)
        } catch (e: Exception) {
            AppThemeMode.SYSTEM
        }
    }

    suspend fun saveThemeMode(mode: AppThemeMode) {
        context.dataStore.edit { preferences ->
            preferences[THEME_MODE_KEY] = mode.name
        }
    }
}
