package com.liftr.data.local.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsDataStoreCalibrationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var prefs: DataStore<Preferences>
    private lateinit var store: SettingsDataStore
    private val anthroKey = stringPreferencesKey("anthropometric_data_json")

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.IO + Job())
        prefs = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("settings.preferences_pb") }
        store = SettingsDataStore(prefs)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun storedJson(): String? = runBlocking { prefs.data.first()[anthroKey] }

    private fun fullCalibration(heightM: Float) = CalibrationData(
        pixelsPerMeter = 800f,
        userHeight = heightM,
        shoulderWidth = 0.41f,
        anthropometricData = AnthropometricData.getDefaultRatios(heightM, 82.5f)
    )

    private fun bareCalibration(heightM: Float) = CalibrationData.fromUserInput(heightCm = heightM * 100f)

    @Test
    fun `recalibrated height survives saving anthropometric edits`() = runBlocking {
        store.saveCalibration(fullCalibration(1.70f))
        store.saveCalibration(bareCalibration(1.855f))
        val before = Json.parseToJsonElement(storedJson()!!).jsonObject

        // The details screen reads the stored data and writes it back.
        val stored = store.calibrationData.first()!!.anthropometricData!!
        store.saveAnthropometricData(stored)

        assertEquals(1.855f, store.calibrationData.first()!!.userHeight, 0f)
        assertEquals(1.855f, store.calibrationData.first()!!.anthropometricData!!.userHeight, 0f)
        // Every other field kept its stored value.
        val after = Json.parseToJsonElement(storedJson()!!).jsonObject
        assertEquals(before.filterKeys { it != "userHeight" }, after.filterKeys { it != "userHeight" })
        assertEquals(82.5f, stored.userWeight!!, 0f)
    }

    @Test
    fun `recalibration rewrites only userHeight in the stored json`() = runBlocking {
        store.saveCalibration(fullCalibration(1.70f))
        val before: JsonObject = Json.parseToJsonElement(storedJson()!!).jsonObject
        store.saveCalibration(bareCalibration(1.82f))
        val after: JsonObject = Json.parseToJsonElement(storedJson()!!).jsonObject

        assertEquals(before.keys, after.keys)
        assertEquals(1.82f, after["userHeight"]!!.toString().toFloat(), 0f)
        assertEquals(before.filterKeys { it != "userHeight" }, after.filterKeys { it != "userHeight" })
        assertEquals(1.82f, store.calibrationData.first()!!.userHeight, 0f)
    }

    @Test
    fun `recalibration with fresh anthropometrics replaces the stored json`() = runBlocking {
        store.saveCalibration(fullCalibration(1.70f))
        store.saveCalibration(fullCalibration(1.90f))
        assertEquals(1.90f, store.calibrationData.first()!!.anthropometricData!!.userHeight, 0f)
    }

    @Test
    fun `recalibration without stored anthropometrics stores none`() = runBlocking {
        store.saveCalibration(bareCalibration(1.82f))
        assertNull(storedJson())
        assertNull(store.calibrationData.first()!!.anthropometricData)
    }

    @Test
    fun `unparsable or empty stored json is left untouched on recalibration`() = runBlocking {
        for (raw in listOf("", "{not json", "[1,2]", "null")) {
            prefs.edit { it[anthroKey] = raw }
            store.saveCalibration(bareCalibration(1.82f))
            assertEquals("stored value must not be wiped: '$raw'", raw, storedJson())
            assertEquals(1.82f, store.calibrationData.first()!!.userHeight, 0f)
        }
    }

    @Test
    fun `stored json without userHeight gets the new height`() = runBlocking {
        prefs.edit { it[anthroKey] = """{"headHeightRatio":0.13}""" }
        store.saveCalibration(bareCalibration(1.82f))
        val obj = Json.parseToJsonElement(storedJson()!!).jsonObject
        assertEquals("0.13", obj["headHeightRatio"].toString())
        assertNotNull(obj["userHeight"])
    }

    @Test
    fun `default flag is stored under the settings key and reads false when absent`() = runBlocking {
        val key = booleanPreferencesKey(com.liftr.domain.repository.SettingsKeys.CALIBRATION_IS_DEFAULT)
        assertNull(prefs.data.first()[key])
        store.saveCalibration(bareCalibration(1.70f))
        assertNull("saveCalibration must not touch the flag", prefs.data.first()[key])
    }
}
