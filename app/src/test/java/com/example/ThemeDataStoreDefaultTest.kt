package com.example

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.AppThemeMode
import com.example.data.repository.BmaxRepository
import com.example.data.repository.ThemeDataStore
import com.example.data.repository.dataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Kontraksi default tema di seluruh aplikasi:
 * - ThemeDataStore (fallback & nilai korup) harus SYSTEM, selaras dengan
 *   BmaxRepository yang berdefault AppThemeMode.SYSTEM.
 * - Nilai tersimpan yang valid tetap dihormati (fallback hanya saat absen/korup).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemeDataStoreDefaultTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `default fallback is SYSTEM when nothing saved`() = runBlocking {
        val mode = withTimeout(10_000) { ThemeDataStore(context()).themeModeFlow.first() }
        assertEquals(AppThemeMode.SYSTEM, mode)
    }

    @Test
    fun `saved mode overrides fallback`() = runBlocking {
        val store = ThemeDataStore(context())
        store.saveThemeMode(AppThemeMode.LIGHT)

        val mode = withTimeout(10_000) { store.themeModeFlow.first() }

        assertEquals(AppThemeMode.LIGHT, mode)
    }

    @Test
    fun `corrupt stored value falls back to SYSTEM`() = runBlocking {
        val ctx = context()
        withTimeout(10_000) {
            ctx.dataStore.edit { it[stringPreferencesKey("theme_mode")] = "TIDAK_ADA" }
        }

        val mode = withTimeout(10_000) { ThemeDataStore(ctx).themeModeFlow.first() }

        assertEquals(AppThemeMode.SYSTEM, mode)
    }

    @Test
    fun `store default matches repository default SYSTEM`() {
        val repository = BmaxRepository(context())

        assertEquals(AppThemeMode.SYSTEM, repository.themeMode.value)
    }
}
