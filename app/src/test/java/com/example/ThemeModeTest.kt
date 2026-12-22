package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.AppThemeMode
import com.example.data.repository.BmaxRepository
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemeModeTest {

    private lateinit var context: Context
    private lateinit var repository: BmaxRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        repository = BmaxRepository(context)
    }

    @Test
    fun testDefaultThemeIsSystem() {
        assertEquals(AppThemeMode.SYSTEM, repository.themeMode.value)
    }

    @Test
    fun testSetThemeModeOutdoor() {
        repository.setThemeMode(AppThemeMode.OUTDOOR)
        assertEquals(AppThemeMode.OUTDOOR, repository.themeMode.value)
    }

    @Test
    fun testSetThemeModeLight() {
        repository.setThemeMode(AppThemeMode.LIGHT)
        assertEquals(AppThemeMode.LIGHT, repository.themeMode.value)
    }

    @Test
    fun testSetThemeModeDark() {
        repository.setThemeMode(AppThemeMode.DARK)
        assertEquals(AppThemeMode.DARK, repository.themeMode.value)
    }
}
