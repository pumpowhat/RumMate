package com.group6.roommate.core.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.UUID
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class TokenStore internal constructor(private val dataStore: DataStore<Preferences>) {
    private val sessionId = stringPreferencesKey("session_id")
    private val revision = longPreferencesKey("revision")
    private val accessToken = stringPreferencesKey("access_token")
    private val refreshToken = stringPreferencesKey("refresh_token")
    private val expired = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val isSignedIn = dataStore.data.map { read(it) != null }.distinctUntilChanged()

    /** Notification for foreground UI. Use isSignedIn to route based on the persisted state. */
    val logoutEvents = expired.asSharedFlow()

    suspend fun save(accessToken: String, refreshToken: String) {
        require(accessToken.isNotBlank() && refreshToken.isNotBlank())
        dataStore.edit { preferences ->
            preferences[sessionId] = UUID.randomUUID().toString()
            preferences[revision] = 0L
            preferences[this.accessToken] = accessToken
            preferences[this.refreshToken] = refreshToken
        }
    }

    suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    internal suspend fun current(): TokenSession? = read(dataStore.data.first())

    internal suspend fun rotate(previous: TokenSession, updated: RefreshResponse): Boolean {
        var replaced = false
        dataStore.edit { preferences ->
            if (read(preferences) == previous) {
                preferences[revision] = previous.revision + 1
                preferences[accessToken] = updated.accessToken
                preferences[refreshToken] = updated.refreshToken
                replaced = true
            }
        }
        return replaced
    }

    internal suspend fun expire(previous: TokenSession) {
        var cleared = false
        dataStore.edit { preferences ->
            if (read(preferences) == previous) {
                preferences.clear()
                cleared = true
            }
        }
        if (cleared) expired.tryEmit(Unit)
    }

    private fun read(preferences: Preferences): TokenSession? {
        return TokenSession(
            id = preferences[sessionId] ?: return null,
            revision = preferences[revision] ?: return null,
            accessToken = preferences[accessToken] ?: return null,
            refreshToken = preferences[refreshToken] ?: return null,
        )
    }
}

internal data class TokenSession(
    val id: String,
    val revision: Long,
    val accessToken: String,
    val refreshToken: String,
)
