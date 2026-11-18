package com.liftr.ui.screens.anthropometric

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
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
        val vm = AnthropometricDetailsViewModel(repo)
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.hasData } }
        edit(vm)
        val saved = CompletableDeferred<Unit>()
        vm.onSave { saved.complete(Unit) }
        withTimeout(TIMEOUT_MS) { saved.await() }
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
}
