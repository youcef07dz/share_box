package com.example.data.prefs

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.transfer.model.WifiBand
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.shareBoxDataStore: DataStore<Preferences> by preferencesDataStore(name = "sharebox_prefs")

data class ShareBoxSettings(
    val deviceId: String,
    val deviceName: String,
    val preferredBand: WifiBand,
    val parallelStreams: Int,
    val verifySha256: Boolean,
    val keepServiceRunningInBg: Boolean,
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val PREFERRED_BAND = stringPreferencesKey("preferred_band")
        val PARALLEL_STREAMS = intPreferencesKey("parallel_streams")
        val VERIFY_SHA256 = booleanPreferencesKey("verify_sha256")
        val KEEP_SERVICE_BG = booleanPreferencesKey("keep_service_bg")
    }

    val settings: Flow<ShareBoxSettings> = context.shareBoxDataStore.data.map { prefs ->
        val defaultName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
            .trim()
            .take(28)
            .ifEmpty { "Android Device" }
        val bandName = prefs[Keys.PREFERRED_BAND]
        val band = WifiBand.entries.firstOrNull { it.name == bandName } ?: WifiBand.AUTO_DUAL
        ShareBoxSettings(
            deviceId = prefs[Keys.DEVICE_ID] ?: "sb-${UUID.randomUUID().toString().take(8)}",
            deviceName = prefs[Keys.DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: defaultName,
            preferredBand = band,
            parallelStreams = (prefs[Keys.PARALLEL_STREAMS] ?: 4).coerceIn(1, 4),
            verifySha256 = prefs[Keys.VERIFY_SHA256] ?: true,
            keepServiceRunningInBg = prefs[Keys.KEEP_SERVICE_BG] ?: true,
        )
    }

    suspend fun ensureDeviceId(): String {
        var result = ""
        context.shareBoxDataStore.edit { prefs ->
            val existing = prefs[Keys.DEVICE_ID]
            if (existing.isNullOrBlank()) {
                val created = "sb-${UUID.randomUUID().toString().take(8)}"
                prefs[Keys.DEVICE_ID] = created
                result = created
            } else {
                result = existing
            }
        }
        return result
    }

    suspend fun setDeviceName(name: String) {
        val cleaned = name.trim().take(32)
        if (cleaned.isEmpty()) return
        context.shareBoxDataStore.edit { it[Keys.DEVICE_NAME] = cleaned }
    }

    suspend fun setPreferredBand(band: WifiBand) {
        context.shareBoxDataStore.edit { it[Keys.PREFERRED_BAND] = band.name }
    }

    suspend fun setParallelStreams(count: Int) {
        context.shareBoxDataStore.edit { it[Keys.PARALLEL_STREAMS] = count.coerceIn(1, 4) }
    }

    suspend fun setVerifySha256(enabled: Boolean) {
        context.shareBoxDataStore.edit { it[Keys.VERIFY_SHA256] = enabled }
    }

    suspend fun setKeepServiceRunningInBg(enabled: Boolean) {
        context.shareBoxDataStore.edit { it[Keys.KEEP_SERVICE_BG] = enabled }
    }
}
