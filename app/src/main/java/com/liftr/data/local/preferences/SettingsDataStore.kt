package com.liftr.data.local.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.repository.SettingsKeys
import com.liftr.util.Constants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsDataStore @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {
    private val keyUserHeight = floatPreferencesKey(Constants.KEY_USER_HEIGHT)
    private val keyShoulderWidth = floatPreferencesKey(Constants.KEY_SHOULDER_WIDTH)
    private val keyPixelsPerMeter = floatPreferencesKey(Constants.KEY_PIXELS_PER_METER)
    private val keyIsCalibrated = booleanPreferencesKey(Constants.KEY_IS_CALIBRATED)
    private val keyAnthropometricData = stringPreferencesKey("anthropometric_data_json")
    private val keyCalibrationIsDefault = booleanPreferencesKey(SettingsKeys.CALIBRATION_IS_DEFAULT)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val isCalibrated: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[keyIsCalibrated] ?: false
    }

    val calibrationData: Flow<CalibrationData?> = dataStore.data.map { preferences ->
        val height = preferences[keyUserHeight]
        val shoulderWidth = preferences[keyShoulderWidth]
        val pixelsPerMeter = preferences[keyPixelsPerMeter]
        val anthropometricJson = preferences[keyAnthropometricData]

        // Deserialize anthropometric data if present
        val anthropometricData = anthropometricJson?.let {
            try {
                json.decodeFromString<AnthropometricData>(it)
            } catch (e: Exception) {
                null // Failed to parse, ignore
            }
        }

        if (height != null && shoulderWidth != null && pixelsPerMeter != null) {
            CalibrationData(
                pixelsPerMeter = pixelsPerMeter,
                userHeight = height,
                shoulderWidth = shoulderWidth,
                anthropometricData = anthropometricData
            )
        } else {
            null
        }
    }

    /** [isDefault] is written in the same edit as the height; null leaves the flag as it is. */
    suspend fun saveCalibration(calibrationData: CalibrationData, isDefault: Boolean? = null) {
        dataStore.edit { preferences ->
            isDefault?.let { preferences[keyCalibrationIsDefault] = it }
            preferences[keyUserHeight] = calibrationData.userHeight
            preferences[keyShoulderWidth] = calibrationData.shoulderWidth
            preferences[keyPixelsPerMeter] = calibrationData.pixelsPerMeter
            preferences[keyIsCalibrated] = true

            // Serialize and save anthropometric data if present
            val anthroData = calibrationData.anthropometricData
            if (anthroData != null) {
                preferences[keyAnthropometricData] = json.encodeToString(anthroData)
            } else {
                // Recalibrated without measurements: the stored ones must not keep the old
                // height, or the body-measurements screen would write it back over this one.
                preferences[keyAnthropometricData]?.let { stored ->
                    withUserHeight(stored, calibrationData.userHeight)?.let {
                        preferences[keyAnthropometricData] = it
                    }
                }
            }
        }
    }

    /**
     * Returns [stored] with only `userHeight` replaced, every other field untouched, or null
     * when it is empty or not a JSON object, or the height is not a positive finite number
     * (the caller then leaves the stored value as is). NaN or infinity would make the stored
     * JSON undecodable and drop every measurement.
     */
    private fun withUserHeight(stored: String, heightMeters: Float): String? {
        val validHeight = heightMeters.isFinite() && heightMeters > 0f
        val obj = if (validHeight) runCatching { json.parseToJsonElement(stored) as? JsonObject }.getOrNull() else null
        return obj?.let { JsonObject(it + ("userHeight" to JsonPrimitive(heightMeters))).toString() }
    }

    suspend fun updatePixelsPerMeter(pixelsPerMeter: Float) {
        dataStore.edit { preferences ->
            preferences[keyPixelsPerMeter] = pixelsPerMeter
        }
    }

    suspend fun saveAnthropometricData(anthropometricData: AnthropometricData) {
        dataStore.edit { preferences ->
            // Serialize and save anthropometric data
            preferences[keyAnthropometricData] = json.encodeToString(anthropometricData)

            // Update height in calibration data if it changed. A height that differs from
            // the stored one is no longer the skip default.
            if (preferences[keyUserHeight] != anthropometricData.userHeight &&
                preferences[keyCalibrationIsDefault] == true
            ) {
                preferences[keyCalibrationIsDefault] = false
            }
            preferences[keyUserHeight] = anthropometricData.userHeight
        }
    }

    suspend fun clearCalibration() {
        dataStore.edit { preferences ->
            preferences.remove(keyUserHeight)
            preferences.remove(keyShoulderWidth)
            preferences.remove(keyPixelsPerMeter)
            preferences[keyIsCalibrated] = false
            preferences.remove(keyAnthropometricData)
        }
    }
}
