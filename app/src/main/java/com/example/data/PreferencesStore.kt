package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.renderer.ShowroomBackdrop
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "s18_preferences")

data class ShowroomSettings(
    val savedFolderUri: String? = null,
    val savedFolderLabel: String? = null,
    val preferHiLod: Boolean = true,
    val autoRotateDefault: Boolean = false,
    val defaultBackdrop: ShowroomBackdrop = ShowroomBackdrop.OBSIDIAN_STUDIO,
    val onlineProcessingEnabled: Boolean = false,
    val processingServerUrl: String = "",
    val aesKeyHex: String = ""
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val SAVED_FOLDER_URI = stringPreferencesKey("saved_folder_uri")
        val SAVED_FOLDER_LABEL = stringPreferencesKey("saved_folder_label")
        val PREFER_HI_LOD = booleanPreferencesKey("prefer_hi_lod")
        val AUTO_ROTATE = booleanPreferencesKey("auto_rotate_default")
        val DEFAULT_BACKDROP = stringPreferencesKey("default_backdrop")
        val ONLINE_ENABLED = booleanPreferencesKey("online_processing_enabled")
        val SERVER_URL = stringPreferencesKey("processing_server_url")
        val AES_KEY_HEX = stringPreferencesKey("aes_key_hex")
    }

    val settings: Flow<ShowroomSettings> = context.dataStore.data.map { prefs ->
        val backdropName = prefs[Keys.DEFAULT_BACKDROP] ?: ShowroomBackdrop.OBSIDIAN_STUDIO.name
        val backdrop = ShowroomBackdrop.entries.firstOrNull { it.name == backdropName }
            ?: ShowroomBackdrop.OBSIDIAN_STUDIO
        ShowroomSettings(
            savedFolderUri = prefs[Keys.SAVED_FOLDER_URI],
            savedFolderLabel = prefs[Keys.SAVED_FOLDER_LABEL],
            preferHiLod = prefs[Keys.PREFER_HI_LOD] ?: true,
            autoRotateDefault = prefs[Keys.AUTO_ROTATE] ?: false,
            defaultBackdrop = backdrop,
            onlineProcessingEnabled = prefs[Keys.ONLINE_ENABLED] ?: false,
            processingServerUrl = prefs[Keys.SERVER_URL] ?: "",
            aesKeyHex = prefs[Keys.AES_KEY_HEX] ?: ""
        )
    }

    suspend fun saveFolder(uri: String, label: String) {
        context.dataStore.edit {
            it[Keys.SAVED_FOLDER_URI] = uri
            it[Keys.SAVED_FOLDER_LABEL] = label
        }
    }

    suspend fun setPreferHiLod(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PREFER_HI_LOD] = enabled }
    }

    suspend fun setAutoRotateDefault(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_ROTATE] = enabled }
    }

    suspend fun setDefaultBackdrop(backdrop: ShowroomBackdrop) {
        context.dataStore.edit { it[Keys.DEFAULT_BACKDROP] = backdrop.name }
    }

    suspend fun setOnlineProcessingEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ONLINE_ENABLED] = enabled }
    }

    suspend fun setProcessingServerUrl(url: String) {
        context.dataStore.edit { it[Keys.SERVER_URL] = url.trim() }
    }

    suspend fun setAesKeyHex(hex: String) {
        context.dataStore.edit { it[Keys.AES_KEY_HEX] = hex.trim() }
    }
}
