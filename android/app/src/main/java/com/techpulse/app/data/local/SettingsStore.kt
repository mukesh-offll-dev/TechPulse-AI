package com.techpulse.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "techpulse_settings")

enum class ThemeMode { SYSTEM, DARK, LIGHT }

/** Small device-local settings (DataStore). Content lives in Room; preferences that matter live on the server. */
@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {
    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val SYNC_CURSOR = longPreferencesKey("sync_cursor")
        val LAST_SYNC = longPreferencesKey("last_sync_at")
        val LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")
        val FCM_TOKEN = stringPreferencesKey("fcm_token")
        val REGISTERED_TOKEN = stringPreferencesKey("registered_token")
        val ACCOUNT_UID = stringPreferencesKey("account_uid")
        val PREFS_CACHE = stringPreferencesKey("preferences_cache")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
    }

    /** Device-level: the intro is shown once per install, before the first sign-in. */
    val onboardingDone: Flow<Boolean> = context.dataStore.data.map { it[Keys.ONBOARDING_DONE] ?: false }
    suspend fun setOnboardingDone() = context.dataStore.edit { it[Keys.ONBOARDING_DONE] = true }

    val theme: Flow<ThemeMode> = context.dataStore.data.map { p ->
        p[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK
    }
    val lastSyncAt: Flow<Long?> = context.dataStore.data.map { it[Keys.LAST_SYNC] }
    val lastSyncError: Flow<String?> = context.dataStore.data.map { it[Keys.LAST_SYNC_ERROR] }
    val preferencesCache: Flow<String?> = context.dataStore.data.map { it[Keys.PREFS_CACHE] }

    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.THEME] = mode.name }

    suspend fun syncCursor(): Long = context.dataStore.data.first()[Keys.SYNC_CURSOR] ?: 0L
    suspend fun setSyncCursor(cursor: Long) = context.dataStore.edit { it[Keys.SYNC_CURSOR] = cursor }

    suspend fun markSynced(error: String?) = context.dataStore.edit {
        if (error == null) {
            it[Keys.LAST_SYNC] = System.currentTimeMillis()
            it.remove(Keys.LAST_SYNC_ERROR)
        } else it[Keys.LAST_SYNC_ERROR] = error
    }

    suspend fun fcmToken(): String? = context.dataStore.data.first()[Keys.FCM_TOKEN]
    suspend fun setFcmToken(token: String) = context.dataStore.edit { it[Keys.FCM_TOKEN] = token }
    suspend fun registeredToken(): String? = context.dataStore.data.first()[Keys.REGISTERED_TOKEN]
    suspend fun setRegisteredToken(token: String?) = context.dataStore.edit {
        if (token == null) it.remove(Keys.REGISTERED_TOKEN) else it[Keys.REGISTERED_TOKEN] = token
    }

    suspend fun accountUid(): String? = context.dataStore.data.first()[Keys.ACCOUNT_UID]
    suspend fun setAccountUid(uid: String?) = context.dataStore.edit {
        if (uid == null) it.remove(Keys.ACCOUNT_UID) else it[Keys.ACCOUNT_UID] = uid
    }

    suspend fun setPreferencesCache(json: String) = context.dataStore.edit { it[Keys.PREFS_CACHE] = json }

    /** Account-scoped data is wiped on sign-out / account switch; device settings (theme, FCM token) stay. */
    suspend fun clearAccountData() = context.dataStore.edit {
        it.remove(Keys.SYNC_CURSOR); it.remove(Keys.LAST_SYNC); it.remove(Keys.LAST_SYNC_ERROR)
        it.remove(Keys.REGISTERED_TOKEN); it.remove(Keys.ACCOUNT_UID); it.remove(Keys.PREFS_CACHE)
    }
}
