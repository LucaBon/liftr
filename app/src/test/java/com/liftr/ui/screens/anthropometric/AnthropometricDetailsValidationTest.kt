package com.liftr.ui.screens.anthropometric

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Field limits, comma input and refused saves, over the real repository and a real DataStore file. */
@OptIn(ExperimentalCoroutinesApi::class)
class AnthropometricDetailsValidationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val models = mutableListOf<AnthropometricDetailsViewModel>()
    private lateinit var scope: CoroutineScope
    private lateinit var prefs: DataStore<Preferences>
    private lateinit var store: SettingsDataStore
    private lateinit var repo: CalibrationRepositoryImpl
    private lateinit var original: AnthropometricData

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }

    @Before
    fun setUp() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        scope = CoroutineScope(Dispatchers.IO + Job())
        prefs = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("settings.preferences_pb") }
        store = SettingsDataStore(prefs)
        repo = CalibrationRepositoryImpl(store, mockk(relaxed = true))
        val data = AnthropometricData.getDefaultRatios(1.80f, 82.5f)
        store.saveCalibration(CalibrationData(800f, 1.80f, 0.41f, data))
        original = stored()
    }

    @After
    fun tearDown() {
        // They keep watching the store: stop them while there is still a main dispatcher.
        models.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
        scope.cancel()
    }

    private suspend fun stored() = store.calibrationData.first()!!.anthropometricData!!

    private suspend fun open(): AnthropometricDetailsViewModel {
        val vm = AnthropometricDetailsViewModel(repo).also { models += it }
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.hasData } }
        return vm
    }

    /**
     * True when the save wrote and closed the screen. A refusal returns before any suspension
     * (the test dispatcher is unconfined), so it is visible in the state at once; a real save
     * suspends on the store and is awaited.
     */
    private suspend fun AnthropometricDetailsViewModel.saveAndWait(): Boolean {
        val saved = CompletableDeferred<Unit>()
        onSave { saved.complete(Unit) }
        val refused = !saved.isCompleted && uiState.value.saveAttempted && uiState.value.fieldErrors.isNotEmpty()
        if (!saved.isCompleted && !refused) withTimeout(TIMEOUT_MS) { saved.await() }
        return !refused
    }

    private fun AnthropometricDetailsViewModel.error(field: BodyField) = uiState.value.fieldErrors[field]

    @Test
    fun `a comma weight is accepted and stored`() = runBlocking {
        val vm = open()
        vm.onUserWeightChanged("72,5")
        assertNull(vm.error(BodyField.WEIGHT))
        assertTrue(vm.saveAndWait())
        assertEquals(72.5f, stored().userWeight!!, 0f)
    }

    @Test
    fun `a comma height and segment are accepted and stored`() = runBlocking {
        val vm = open()
        vm.onUserHeightChanged("185,5")
        vm.onTorsoHeightChanged("52,5")
        assertTrue(vm.uiState.value.fieldErrors.isEmpty())
        assertTrue(vm.saveAndWait())
        assertEquals(1.855f, stored().userHeight, 1e-6f)
        assertEquals(0.525f / 1.855f, stored().torsoHeightRatio, 1e-6f)
    }

    @Test
    fun `height outside 100 to 250 cm is an error and the save is refused`() = runBlocking {
        for (bad in listOf("18", "1855", "99.9", "250.1", "0")) {
            val vm = open()
            vm.onFieldFocusLost(BodyField.HEIGHT)
            vm.onUserHeightChanged(bad)
            assertEquals(bad, FieldError.HEIGHT_RANGE, vm.error(BodyField.HEIGHT))
            assertFalse(bad, vm.saveAndWait())
            assertEquals(bad, original, stored())
        }
    }

    @Test
    fun `height limits are inclusive`() = runBlocking {
        val vm = open()
        vm.onUserHeightChanged("100")
        assertNull(vm.error(BodyField.HEIGHT))
        vm.onUserHeightChanged("250")
        assertNull(vm.error(BodyField.HEIGHT))
    }

    @Test
    fun `malformed text is a number error at once and the save is refused`() = runBlocking {
        for (bad in listOf("72,5,", "7e1", "-1", "abc", "1.2.3", "9".repeat(50))) {
            val vm = open()
            vm.onUserHeightChanged(bad)
            assertEquals(bad, FieldError.NOT_A_NUMBER, vm.error(BodyField.HEIGHT))
            assertFalse(bad, vm.saveAndWait())
            assertEquals(bad, original, stored())
        }
    }

    @Test
    fun `a range error shows only after the field lost focus or a save attempt`() = runBlocking {
        val vm = open()
        vm.onUserHeightChanged("1")
        vm.onUserHeightChanged("18")
        assertNull(vm.error(BodyField.HEIGHT))
        vm.onFieldFocusLost(BodyField.HEIGHT)
        assertEquals(FieldError.HEIGHT_RANGE, vm.error(BodyField.HEIGHT))
        vm.onUserHeightChanged("185")
        assertNull(vm.error(BodyField.HEIGHT))

        val other = open()
        other.onUserWeightChanged("7")
        assertNull(other.error(BodyField.WEIGHT))
        assertFalse(other.saveAndWait())
        assertEquals(FieldError.WEIGHT_RANGE, other.error(BodyField.WEIGHT))
        assertTrue(other.uiState.value.saveAttempted)
    }

    @Test
    fun `a blank field shows its error only after focus loss or a save attempt`() = runBlocking {
        val vm = open()
        vm.onNeckHeightChanged("")
        assertNull(vm.error(BodyField.NECK))
        vm.onFieldFocusLost(BodyField.NECK)
        assertEquals(FieldError.NOT_A_NUMBER, vm.error(BodyField.NECK))

        val other = open()
        other.onTorsoHeightChanged("")
        assertFalse(other.saveAndWait())
        assertEquals(FieldError.NOT_A_NUMBER, other.error(BodyField.TORSO))
        assertEquals(original, stored())
    }

    @Test
    fun `save stays available while errors are hidden and marks every error on tap`() = runBlocking {
        val vm = open()
        vm.onUserHeightChanged("18")
        vm.onShinLengthChanged("")
        assertTrue(vm.error(BodyField.HEIGHT) == null && vm.error(BodyField.SHIN) == null)
        assertFalse(vm.saveAndWait())
        assertEquals(FieldError.HEIGHT_RANGE, vm.error(BodyField.HEIGHT))
        assertEquals(FieldError.NOT_A_NUMBER, vm.error(BodyField.SHIN))
        assertEquals(original, stored())
    }

    @Test
    fun `segment limits are exact at the boundaries`() = runBlocking {
        val vm = open() // 180 cm
        listOf(BodyField.SHOULDER_WIDTH, BodyField.HIP_WIDTH, BodyField.FOREARM).forEach { vm.onFieldFocusLost(it) }
        vm.onShoulderWidthChanged("19.9"); assertEquals(FieldError.SHOULDER_RANGE, vm.error(BodyField.SHOULDER_WIDTH))
        vm.onShoulderWidthChanged("20"); assertNull(vm.error(BodyField.SHOULDER_WIDTH))
        vm.onShoulderWidthChanged("80"); assertNull(vm.error(BodyField.SHOULDER_WIDTH))
        vm.onShoulderWidthChanged("80.1"); assertEquals(FieldError.SHOULDER_RANGE, vm.error(BodyField.SHOULDER_WIDTH))
        vm.onHipWidthChanged("72"); assertNull(vm.error(BodyField.HIP_WIDTH))
        vm.onHipWidthChanged("72.1"); assertEquals(FieldError.TOO_LONG_FOR_HEIGHT, vm.error(BodyField.HIP_WIDTH))
        vm.onForearmLengthChanged("90"); assertNull(vm.error(BodyField.FOREARM))
        vm.onForearmLengthChanged("90.1"); assertEquals(FieldError.TOO_LONG_FOR_HEIGHT, vm.error(BodyField.FOREARM))
        vm.onForearmLengthChanged("0"); assertEquals(FieldError.NOT_POSITIVE, vm.error(BodyField.FOREARM))
        vm.onHipWidthChanged("-3"); assertEquals(FieldError.NOT_A_NUMBER, vm.error(BodyField.HIP_WIDTH))
    }

    @Test
    fun `a segment is limited by the height as typed`() = runBlocking {
        val vm = open()
        vm.onUserHeightChanged("100")
        vm.onTorsoHeightChanged("50")
        assertNull(vm.error(BodyField.TORSO))
        vm.onTorsoHeightChanged("50.1")
        vm.onFieldFocusLost(BodyField.TORSO)
        assertEquals(FieldError.TOO_LONG_FOR_HEIGHT, vm.error(BodyField.TORSO))
    }

    @Test
    fun `an untouched segment is flagged after the height is lowered below it`() = runBlocking {
        store.saveCalibration(
            CalibrationData(800f, 1.80f, 0.41f, original.copy(upperLegHeightRatio = 0.4f)) // 72 cm
        )
        val vm = open()
        assertTrue(vm.uiState.value.fieldErrors.isEmpty())
        vm.onUserHeightChanged("100")
        vm.onFieldFocusLost(BodyField.UPPER_LEG)
        assertEquals(FieldError.TOO_LONG_FOR_HEIGHT, vm.error(BodyField.UPPER_LEG))
        assertFalse(vm.saveAndWait())
    }

    @Test
    fun `a blank weight clears the stored weight`() = runBlocking {
        val vm = open()
        vm.onUserWeightChanged("")
        assertTrue(vm.saveAndWait())
        assertNull(stored().userWeight)
    }

    @Test
    fun `stored values already out of range carry a hint, do not block, and clear when fixed`() = runBlocking {
        val seed = AnthropometricData.getDefaultRatios(0.18f, 15f).copy(forearmLengthRatio = 11f) // 198 cm
        store.saveCalibration(CalibrationData(800f, 0.18f, 0.41f, seed))
        val vm = open()
        // The shoulder width (default ratio of an 18 cm height) is below 20 cm as well.
        assertEquals(
            setOf(BodyField.HEIGHT, BodyField.WEIGHT, BodyField.FOREARM, BodyField.SHOULDER_WIDTH),
            vm.uiState.value.hints
        )
        assertTrue(vm.uiState.value.fieldErrors.isEmpty())

        vm.onUserWeightChanged("72,5")
        assertTrue(BodyField.WEIGHT !in vm.uiState.value.hints)
        vm.onUserHeightChanged("180")
        assertTrue(BodyField.HEIGHT !in vm.uiState.value.hints)
        // The forearm is still 198 cm and its text is untouched: still hinted, never an error.
        assertTrue(BodyField.FOREARM in vm.uiState.value.hints)
        assertNull(vm.error(BodyField.FOREARM))
    }

    @Test
    fun `an unrelated edit saves while other stored values are out of range`() = runBlocking {
        val seed = AnthropometricData.getDefaultRatios(0.18f, 15f).copy(forearmLengthRatio = 11f)
        store.saveCalibration(CalibrationData(800f, 0.18f, 0.41f, seed))
        val vm = open()
        vm.onNeckHeightChanged("1.5")
        assertTrue(vm.saveAndWait())
        assertEquals(0.015f / 0.18f, stored().neckHeightRatio, 1e-6f)
        assertEquals(0.18f, stored().userHeight, 0f)
    }

    @Test
    fun `with an out of range stored height a typed segment is checked against 250 cm`() = runBlocking {
        val seed = AnthropometricData.getDefaultRatios(0.18f, 70f)
        store.saveCalibration(CalibrationData(800f, 0.18f, 0.41f, seed))
        val vm = open()
        vm.onForearmLengthChanged("125"); assertNull(vm.error(BodyField.FOREARM))
        vm.onForearmLengthChanged("125.1"); vm.onFieldFocusLost(BodyField.FOREARM)
        assertEquals(FieldError.TOO_LONG_FOR_HEIGHT, vm.error(BodyField.FOREARM))
        vm.onUserHeightChanged("200")
        vm.onForearmLengthChanged("100"); assertNull(vm.error(BodyField.FOREARM))
        vm.onForearmLengthChanged("100.1"); assertEquals(FieldError.TOO_LONG_FOR_HEIGHT, vm.error(BodyField.FOREARM))
    }

    @Test
    fun `body weight outside 20 to 500 kg is an error, blank is allowed`() = runBlocking {
        val vm = open()
        vm.onFieldFocusLost(BodyField.WEIGHT)
        for (bad in listOf("19.9", "500.5", "0", "7e1")) {
            vm.onUserWeightChanged(bad)
            assertTrue(bad, vm.error(BodyField.WEIGHT) != null)
        }
        vm.onUserWeightChanged("20")
        assertNull(vm.error(BodyField.WEIGHT))
        vm.onUserWeightChanged("")
        assertNull(vm.error(BodyField.WEIGHT))
    }

    @Test
    fun `an invalid field refuses the save even when another field was valid`() = runBlocking {
        val vm = open()
        vm.onUserWeightChanged("72,5")
        vm.onTorsoHeightChanged("abc")
        assertFalse(vm.saveAndWait())
        assertEquals(original, stored())
    }

    @Test
    fun `untouched fields have no error and an untouched save changes nothing`() = runBlocking {
        val vm = open()
        assertTrue(vm.uiState.value.fieldErrors.isEmpty())
        assertTrue(vm.saveAndWait())
        assertEquals(original, stored().copy(captureTimestamp = original.captureTimestamp))
    }

    @Test
    fun `a failed save shows a resource sentence, not the exception text`() = runBlocking {
        val failing = object : DataStore<Preferences> by prefs {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw java.io.IOException("disk full")
        }
        val failingRepo = CalibrationRepositoryImpl(SettingsDataStore(failing), mockk(relaxed = true))
        val vm = AnthropometricDetailsViewModel(failingRepo).also { models += it }
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.hasData } }
        vm.onShoulderWidthChanged("43")
        vm.onSave { }
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.errorMessage != null } }
        assertEquals(com.liftr.R.string.measure_save_failed, vm.uiState.value.errorMessage)
    }
}
