package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.FloatingPadSize
import com.example.domain.InsertMode
import com.example.domain.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "float_input_prefs")

class UserPreferencesRepository(
    private val context: Context
) {
    private object Keys {
        val AUTO_SHOW_ON_KEYBOARD = booleanPreferencesKey("auto_show_on_keyboard")
        val AUTO_CLEAR_AFTER_SEND = booleanPreferencesKey("auto_clear_after_send")
        val INSERT_MODE = stringPreferencesKey("insert_mode")
        val PAD_SIZE = stringPreferencesKey("pad_size")
        val SYSTEM_OVERLAY_ENABLED = booleanPreferencesKey("system_overlay_enabled")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val insertMode = prefs[Keys.INSERT_MODE]?.let { name ->
            InsertMode.entries.firstOrNull { it.name == name }
        } ?: InsertMode.CURSOR

        val padSize = prefs[Keys.PAD_SIZE]?.let { name ->
            FloatingPadSize.entries.firstOrNull { it.name == name }
        } ?: FloatingPadSize.STANDARD

        UserPreferences(
            autoShowOnKeyboard = prefs[Keys.AUTO_SHOW_ON_KEYBOARD] ?: true,
            autoClearAfterSend = prefs[Keys.AUTO_CLEAR_AFTER_SEND] ?: true,
            insertMode = insertMode,
            padSize = padSize,
            systemOverlayEnabled = prefs[Keys.SYSTEM_OVERLAY_ENABLED] ?: true
        )
    }

    suspend fun setAutoShowOnKeyboard(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SHOW_ON_KEYBOARD] = enabled }
    }

    suspend fun setAutoClearAfterSend(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CLEAR_AFTER_SEND] = enabled }
    }

    suspend fun setInsertMode(mode: InsertMode) {
        context.dataStore.edit { it[Keys.INSERT_MODE] = mode.name }
    }

    suspend fun setPadSize(size: FloatingPadSize) {
        context.dataStore.edit { it[Keys.PAD_SIZE] = size.name }
    }

    suspend fun setSystemOverlayEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SYSTEM_OVERLAY_ENABLED] = enabled }
    }
}
