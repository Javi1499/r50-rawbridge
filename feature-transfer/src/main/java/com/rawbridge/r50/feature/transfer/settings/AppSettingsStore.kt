package com.rawbridge.r50.feature.transfer.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rawbridge.r50.core.ptpip.protocol.PtpConstants
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.rawBridgeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rawbridge_settings",
)

@Singleton
class AppSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val HOST = stringPreferencesKey("host")
        val PORT = intPreferencesKey("port")
        val USE_MOCK = booleanPreferencesKey("use_mock")
        val MOCK_FAIL_ONCE = booleanPreferencesKey("mock_fail_once")
        val ENABLE_EOS_EXT = booleanPreferencesKey("enable_eos_ext")
        val USE_PARTIAL_FALLBACK = booleanPreferencesKey("use_partial_fallback")
        val DEFAULT_LAST_N = intPreferencesKey("default_last_n")
        val WORKING_FOLDER_URI = stringPreferencesKey("working_folder_uri")
        val PREFER_LIGHTROOM = booleanPreferencesKey("prefer_lightroom")
        val CAMERA_WIFI_SSID = stringPreferencesKey("camera_wifi_ssid")
    }

    val settingsFlow: Flow<AppSettings> = context.rawBridgeDataStore.data.map { prefs ->
        AppSettings(
            host = prefs[Keys.HOST] ?: "192.168.1.2",
            port = prefs[Keys.PORT] ?: PtpConstants.DEFAULT_PORT,
            useMockServer = prefs[Keys.USE_MOCK] ?: false,
            mockFailOnce = prefs[Keys.MOCK_FAIL_ONCE] ?: false,
            enableCanonEosExtensions = prefs[Keys.ENABLE_EOS_EXT] ?: false,
            usePartialObjectFallback = prefs[Keys.USE_PARTIAL_FALLBACK] ?: false,
            defaultLastN = prefs[Keys.DEFAULT_LAST_N] ?: 5,
            workingFolderUri = prefs[Keys.WORKING_FOLDER_URI],
            preferLightroom = prefs[Keys.PREFER_LIGHTROOM] ?: true,
            cameraWifiSsid = prefs[Keys.CAMERA_WIFI_SSID] ?: "",
        )
    }

    suspend fun updateEndpoint(host: String, port: Int) {
        context.rawBridgeDataStore.edit { prefs ->
            prefs[Keys.HOST] = host.trim()
            prefs[Keys.PORT] = port.coerceIn(1, 65535)
        }
    }

    suspend fun setUseMockServer(enabled: Boolean) {
        context.rawBridgeDataStore.edit { it[Keys.USE_MOCK] = enabled }
    }

    suspend fun setMockFailOnce(enabled: Boolean) {
        context.rawBridgeDataStore.edit { it[Keys.MOCK_FAIL_ONCE] = enabled }
    }

    suspend fun setCanonEosExtensions(enabled: Boolean) {
        context.rawBridgeDataStore.edit { it[Keys.ENABLE_EOS_EXT] = enabled }
    }

    suspend fun setPartialObjectFallback(enabled: Boolean) {
        context.rawBridgeDataStore.edit { it[Keys.USE_PARTIAL_FALLBACK] = enabled }
    }

    suspend fun setDefaultLastN(count: Int) {
        context.rawBridgeDataStore.edit { it[Keys.DEFAULT_LAST_N] = count.coerceIn(1, 500) }
    }

    suspend fun setWorkingFolderUri(uri: String?) {
        context.rawBridgeDataStore.edit { prefs ->
            if (uri.isNullOrBlank()) prefs.remove(Keys.WORKING_FOLDER_URI)
            else prefs[Keys.WORKING_FOLDER_URI] = uri
        }
    }

    suspend fun setPreferLightroom(prefer: Boolean) {
        context.rawBridgeDataStore.edit { it[Keys.PREFER_LIGHTROOM] = prefer }
    }

    suspend fun setCameraWifiSsid(ssid: String) {
        context.rawBridgeDataStore.edit { it[Keys.CAMERA_WIFI_SSID] = ssid.trim() }
    }
}
