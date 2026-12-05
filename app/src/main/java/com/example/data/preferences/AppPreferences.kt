package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "lombang_prefs")

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val languageCode: String = "id",
    val saveFolderUri: String? = null,
    val saveFolderLabel: String = "Downloads/UnduhKu",
    val defaultConnections: Int = 4,
    val maxParallelDownloads: Int = 2,
    val wifiOnlyDefault: Boolean = false,
    val autoRetryEnabled: Boolean = true,
    val popupBlockerEnabled: Boolean = true,
    val biometricEnabled: Boolean = true,
    val vaultPinHash: String? = null,
    val vaultPinSalt: String? = null
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language_code")
        val SAVE_FOLDER_URI = stringPreferencesKey("save_folder_uri")
        val SAVE_FOLDER_LABEL = stringPreferencesKey("save_folder_label")
        val DEFAULT_CONNECTIONS = intPreferencesKey("default_connections")
        val MAX_PARALLEL = intPreferencesKey("max_parallel_downloads")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only_default")
        val AUTO_RETRY = booleanPreferencesKey("auto_retry_enabled")
        val POPUP_BLOCKER = booleanPreferencesKey("popup_blocker_enabled")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val VAULT_PIN_HASH = stringPreferencesKey("vault_pin_hash")
        val VAULT_PIN_SALT = stringPreferencesKey("vault_pin_salt")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val themeStr = prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name
        UserSettings(
            themeMode = runCatching { ThemeMode.valueOf(themeStr) }.getOrDefault(ThemeMode.DARK),
            languageCode = prefs[Keys.LANGUAGE] ?: "id",
            saveFolderUri = prefs[Keys.SAVE_FOLDER_URI],
            saveFolderLabel = prefs[Keys.SAVE_FOLDER_LABEL] ?: "Downloads/UnduhKu",
            defaultConnections = (prefs[Keys.DEFAULT_CONNECTIONS] ?: 4).coerceIn(1, 4),
            maxParallelDownloads = (prefs[Keys.MAX_PARALLEL] ?: 2).coerceIn(1, 3),
            wifiOnlyDefault = prefs[Keys.WIFI_ONLY] ?: false,
            autoRetryEnabled = prefs[Keys.AUTO_RETRY] ?: true,
            popupBlockerEnabled = prefs[Keys.POPUP_BLOCKER] ?: true,
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: true,
            vaultPinHash = prefs[Keys.VAULT_PIN_HASH],
            vaultPinSalt = prefs[Keys.VAULT_PIN_SALT]
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setLanguage(code: String) {
        context.dataStore.edit { it[Keys.LANGUAGE] = code }
    }

    suspend fun setSaveFolder(uri: String?, label: String) {
        context.dataStore.edit {
            if (uri == null) it.remove(Keys.SAVE_FOLDER_URI) else it[Keys.SAVE_FOLDER_URI] = uri
            it[Keys.SAVE_FOLDER_LABEL] = label
        }
    }

    suspend fun setDefaultConnections(count: Int) {
        context.dataStore.edit { it[Keys.DEFAULT_CONNECTIONS] = count.coerceIn(1, 4) }
    }

    suspend fun setMaxParallelDownloads(count: Int) {
        context.dataStore.edit { it[Keys.MAX_PARALLEL] = count.coerceIn(1, 3) }
    }

    suspend fun setWifiOnlyDefault(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setAutoRetryEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_RETRY] = enabled }
    }

    suspend fun setPopupBlockerEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.POPUP_BLOCKER] = enabled }
    }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun setVaultPin(hash: String, salt: String) {
        context.dataStore.edit {
            it[Keys.VAULT_PIN_HASH] = hash
            it[Keys.VAULT_PIN_SALT] = salt
        }
    }
}
