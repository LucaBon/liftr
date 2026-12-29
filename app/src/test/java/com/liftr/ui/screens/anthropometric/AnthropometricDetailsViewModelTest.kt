package com.liftr.ui.screens.anthropometric

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.viewModelScope
import com.liftr.data.local.preferences.SettingsDataStore
import com.liftr.data.repository.CalibrationRepositoryImpl
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Drives the real details ViewModel over the real repository and a real DataStore file. */
@OptIn(ExperimentalCoroutinesApi::class)
class AnthropometricDetailsViewModelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val models = mutableListOf<AnthropometricDetailsViewModel>()
    private lateinit var scope: CoroutineScope
    private lateinit var prefs: DataStore<Preferences>
    private lateinit var store: SettingsDataStore
    private lateinit var repo: CalibrationRepositoryImpl
    private companion object {
        const val TIMEOUT_MS = 10_000L
    }

    private val anthroKey = stringPreferencesKey("anthropometric_data_json")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        scope = CoroutineScope(Dispatchers.IO + Job())
        prefs = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("settings.preferences_pb") }
        store = SettingsDataStore(prefs)
        repo = CalibrationRepositoryImpl(store, mockk(relaxed = true))
    }

    @After
    fun tearDown() {
        // They keep watching the store: stop them while there is still a main dispatcher.
        models.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
        scope.cancel()
    }

    private fun full(heightM: Float) = CalibrationData(
        pixelsPerMeter = 800f,
        userHeight = heightM,
        shoulderWidth = 0.41f,
        anthropometricData = AnthropometricData.getDefaultRatios(heightM, 82.5f)
    )

    private fun storedJsonHeight(): Float = runBlocking {
        Json.parseToJsonElement(prefs.data.first()[anthroKey]!!).jsonObject["userHeight"].toString().toFloat()
    }

    /** Opens the details screen, edits one measurement (not the height) and saves. */
    private suspend fun editAnotherMeasurementAndSave() {
        openAndSave { it.onShoulderWidthChanged("43") }
    }

    private suspend fun openAndSave(edit: (AnthropometricDetailsViewModel) -> Unit) {
        val vm = AnthropometricDetailsViewModel(repo).also { models += it }
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.hasData } }
        edit(vm)
        val saved = CompletableDeferred<Unit>()
        vm.onSave { saved.complete(Unit) }
        withTimeout(TIMEOUT_MS) { saved.await() }
    }

    @Test
    fun `measurements taken while the screen waits are shown, and typed text is kept until then`() = runBlocking {
        repo.saveCalibration(CalibrationData.fromUserInput(heightCm = 178f))
        val vm = AnthropometricDetailsViewModel(repo).also { models += it }
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.savedHeightCm == "178" } }
        assertEquals("only a height so far", false, vm.uiState.value.hasData)

        repo.saveAnthropometricData(AnthropometricData.getDefaultRatios(1.80f, 82.5f))
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.hasData && it.userHeight == "180" } }

        vm.onUserWeightChanged("90")
        assertEquals("90", vm.uiState.value.userWeight)
        repo.saveAnthropometricData(AnthropometricData.getDefaultRatios(1.82f, 82.5f))
        val refreshed = withTimeout(TIMEOUT_MS) { vm.uiState.first { it.userHeight == "182" } }
        assertEquals("82.5", refreshed.userWeight)
    }

    @Test
    fun `recalibrated height survives saving anthropometric edits`() = runBlocking {
        repo.saveCalibration(full(1.70f))
        repo.saveCalibration(CalibrationData.fromUserInput(heightCm = 185.5f))
        val recalibrated = store.calibrationData.first()!!.userHeight

        editAnotherMeasurementAndSave()

        assertEquals(recalibrated, store.calibrationData.first()!!.userHeight, 0f)
        assertEquals(recalibrated, storedJsonHeight(), 0f)
        assertEquals(1.855f, recalibrated, 1e-6f)
    }

    @Test
    fun `untouched whole centimetre heights are stored unchanged`() = runBlocking {
        for (cm in listOf(105, 106, 117, 118, 209, 210, 211, 212, 234, 235, 236, 237)) {
            repo.saveCalibration(full(1.70f))
            repo.saveCalibration(CalibrationData.fromUserInput(heightCm = cm.toFloat()))
            val recalibrated = store.calibrationData.first()!!.userHeight

            editAnotherMeasurementAndSave()

            assertEquals("height $cm", recalibrated, store.calibrationData.first()!!.userHeight, 0f)
            assertEquals("json height $cm", recalibrated, storedJsonHeight(), 0f)
        }
    }

    @Test
    fun `an edited height is stored as typed`() = runBlocking {
        repo.saveCalibration(full(1.70f))
        openAndSave { it.onUserHeightChanged("182") }
        assertEquals(1.82f, store.calibrationData.first()!!.userHeight, 1e-6f)
    }

    /** Stores [data] as the calibration and returns what the store hands back. */
    private suspend fun storeAnthropometrics(data: AnthropometricData): AnthropometricData {
        store.saveCalibration(CalibrationData(800f, data.userHeight, 0.41f, data))
        return store.calibrationData.first()!!.anthropometricData!!
    }

    private suspend fun stored(): AnthropometricData = store.calibrationData.first()!!.anthropometricData!!

    /** The save stamps a new capture time on purpose; everything else must match. */
    private fun AnthropometricData.sameButStamp(other: AnthropometricData) =
        copy(captureTimestamp = other.captureTimestamp)

    @Test
    fun `an untouched height keeps a stored value the text cannot reproduce`() = runBlocking {
        // 1.8555 m is shown as "185.6": re-parsing the text would store 1.856.
        val original = storeAnthropometrics(AnthropometricData.getDefaultRatios(1.8555f, 82.5f))

        editAnotherMeasurementAndSave()

        assertEquals(1.8555f, store.calibrationData.first()!!.userHeight, 0f)
        assertEquals(1.8555f, storedJsonHeight(), 0f)
        assertEquals(original.userHeight, stored().userHeight, 0f)
    }

    @Test
    fun `an untouched save changes no stored ratio and not the weight`() = runBlocking {
        val original = storeAnthropometrics(AnthropometricData.getDefaultRatios(1.8555f, 82.5f))

        openAndSave { }

        assertEquals(original, stored().sameButStamp(original))
        assertEquals(82.5f, stored().userWeight!!, 0f)
    }

    @Test
    fun `five consecutive untouched saves still equal the original`() = runBlocking {
        val original = storeAnthropometrics(AnthropometricData.getDefaultRatios(1.51f, 82.5f))

        repeat(5) { openAndSave { } }

        assertEquals(original, stored().sameButStamp(original))
    }

    @Test
    fun `editing one segment changes only that ratio`() = runBlocking {
        val original = storeAnthropometrics(AnthropometricData.getDefaultRatios(1.8555f, 82.5f))

        openAndSave { it.onTorsoHeightChanged("50") }

        val saved = stored()
        assertEquals(0.5f / 1.8555f, saved.torsoHeightRatio, 1e-6f)
        assertEquals(original.copy(torsoHeightRatio = saved.torsoHeightRatio), saved.sameButStamp(original))
    }

    @Test
    fun `a 12 cm segment of a 151 cm athlete survives repeated saves`() = runBlocking {
        val seed = AnthropometricData.getDefaultRatios(1.51f, 70f).copy(neckHeightRatio = 0.12f / 1.51f)
        val original = storeAnthropometrics(seed)

        repeat(3) { openAndSave { } }

        assertEquals(original.neckHeightRatio, stored().neckHeightRatio, 0f)
    }

    @Test
    fun `a failed save shows the error and does not close the screen`() = runBlocking {
        val original = storeAnthropometrics(AnthropometricData.getDefaultRatios(1.80f, 82.5f))
        val failing = object : DataStore<Preferences> by prefs {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw java.io.IOException("disk full")
        }
        val vm = AnthropometricDetailsViewModel(
            CalibrationRepositoryImpl(SettingsDataStore(failing), mockk(relaxed = true))
        ).also { models += it }
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.hasData } }
        vm.onShoulderWidthChanged("43")
        var completed = false
        vm.onSave { completed = true }
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.errorMessage != null } }

        assertEquals(false, completed)
        assertEquals(original, stored())
    }
}
