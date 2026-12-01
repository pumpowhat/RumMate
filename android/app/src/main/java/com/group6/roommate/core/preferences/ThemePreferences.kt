package com.group6.roommate.core.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class ThemeMode {
    System, Light, Dark;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }
}

private val Context.themeDataStore by preferencesDataStore(name = "theme_settings")

class ThemePreferences(context: Context) {
    private val dataStore = context.applicationContext.themeDataStore
    private val themeModeKey = stringPreferencesKey("theme_mode")

    val mode = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { preferences ->
            ThemeMode.entries.find { it.name == preferences[themeModeKey] } ?: ThemeMode.System
        }

    suspend fun setMode(mode: ThemeMode) {
        dataStore.edit { it[themeModeKey] = mode.name }
    }
}
