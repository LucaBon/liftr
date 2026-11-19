package com.liftr.data.local.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.liftr.data.repository.CalibrationRepositoryImpl
import com.liftr.data.repository.SettingsRepositoryImpl
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.repository.SettingsKeys
import com.liftr.util.Constants
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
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
    private val heightKey = floatPreferencesKey(Constants.KEY_USER_HEIGHT)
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
        val fresh = AnthropometricData.getDefaultRatios(1.90f, 95f).copy(captureTimestamp = 12345L)
        store.saveCalibration(CalibrationData(800f, 1.90f, 0.41f, fresh))

        assertEquals(Json { encodeDefaults = true }.encodeToString(fresh), storedJson())
        assertEquals(fresh, store.calibrationData.first()!!.anthropometricData)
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

    private val flagKey = booleanPreferencesKey(SettingsKeys.CALIBRATION_IS_DEFAULT)

    private fun flag(): Boolean? = runBlocking { prefs.data.first()[flagKey] }

    private fun settingsRepo() = SettingsRepositoryImpl(prefs, mockk(relaxed = true))

    @Test
    fun `default flag reads false when absent and is read back through the settings repository`() = runBlocking {
        assertEquals(false, settingsRepo().getBooleanSetting(SettingsKeys.CALIBRATION_IS_DEFAULT, false).first())
        store.saveCalibration(bareCalibration(1.70f), isDefault = true)
        assertEquals(true, settingsRepo().getBooleanSetting(SettingsKeys.CALIBRATION_IS_DEFAULT, false).first())
        store.saveCalibration(bareCalibration(1.82f), isDefault = false)
        assertEquals(false, settingsRepo().getBooleanSetting(SettingsKeys.CALIBRATION_IS_DEFAULT, false).first())
    }

    @Test
    fun `a null flag argument leaves the flag as it is`() = runBlocking {
        assertNull(flag())
        store.saveCalibration(bareCalibration(1.70f))
        assertNull(flag())
        store.saveCalibration(bareCalibration(1.70f), isDefault = true)
        store.saveCalibration(bareCalibration(1.82f))
        assertEquals(true, flag())
    }

    @Test
    fun `height and flag land in one write`() = runBlocking {
        store.saveCalibration(bareCalibration(1.70f), isDefault = false)
        val seen = mutableListOf<Pair<Float?, Boolean?>>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            prefs.data.collect { seen += it[heightKey] to it[flagKey] }
        }
        store.saveCalibration(bareCalibration(1.82f), isDefault = true)
        withTimeout(10_000) { while (seen.none { it.first == 1.82f }) delay(10) }
        collector.cancel()

        assertEquals(emptyList<Pair<Float?, Boolean?>>(), seen.filter { it.first == 1.82f && it.second != true })
        // Neither half may land first: no state with the flag set but the old height.
        assertEquals(emptyList<Pair<Float?, Boolean?>>(), seen.filter { it.second == true && it.first != 1.82f })
    }

    @Test
    fun `the repository forwards the default flag to the store`() = runBlocking {
        val repo = CalibrationRepositoryImpl(store, mockk(relaxed = true))
        assertEquals(true, repo.saveCalibration(bareCalibration(1.70f), true).isSuccess)
        assertEquals(true, flag())
        repo.saveCalibration(bareCalibration(1.82f), false)
        assertEquals(false, flag())
    }

    @Test
    fun `saving a different height through the details screen clears the default flag`() = runBlocking {
        store.saveCalibration(bareCalibration(1.70f), isDefault = true)
        store.saveAnthropometricData(AnthropometricData.getDefaultRatios(1.70f, null))
        assertEquals("same height keeps the flag", true, flag())

        store.saveAnthropometricData(AnthropometricData.getDefaultRatios(1.82f, null))
        assertEquals(false, flag())
        assertEquals(1.82f, store.calibrationData.first()!!.userHeight, 0f)
    }

    @Test
    fun `a non finite or non positive height never reaches the stored json`() = runBlocking {
        store.saveCalibration(fullCalibration(1.70f))
        val before = storedJson()
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -1.8f)) {
            store.saveCalibration(CalibrationData(800f, bad, 0.41f))
            assertEquals("height $bad", before, storedJson())
        }
        assertNotNull(store.calibrationData.first()!!.anthropometricData)
    }
}
