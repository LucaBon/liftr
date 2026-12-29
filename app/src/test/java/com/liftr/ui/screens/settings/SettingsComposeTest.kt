package com.liftr.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.domain.repository.SettingsKeys
import com.liftr.domain.repository.SettingsRepository
import com.liftr.ui.screens.anthropometric.AnthropometricDetailsScreen
import com.liftr.ui.screens.anthropometric.AnthropometricDetailsViewModel
import com.liftr.ui.screens.calibration.CalibrationScreen
import com.liftr.ui.screens.calibration.CalibrationViewModel
import com.liftr.ui.screens.workout.RealTimeModeGate
import com.liftr.ui.theme.LiftrTheme
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings and the screens behind them, in Italian with large text, as in a release build. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private val settings = mockk<SettingsRepository>(relaxed = true) {
        every { getBooleanSetting(any(), any()) } answers { flowOf(secondArg<Boolean>()) }
        every { getFloatSetting(any(), any()) } answers { flowOf(secondArg<Float>()) }
        every { getStringSetting(any(), any()) } answers { flowOf(secondArg<String>()) }
        coEvery { saveBooleanSetting(any(), any()) } returns Result.success(Unit)
    }
    private val calibration = mockk<CalibrationRepository>(relaxed = true) {
        every { getCalibrationData() } returns flowOf(CalibrationData.fromUserInput(178f, 42f))
    }
    private val release = object : RealTimeModeGate() {
        override val allowed = false
        override val repCounterAllowed = false
    }
    private var body = 0

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        LiftrTheme {
            val largeText = Density(LocalDensity.current.density, 1.3f)
            CompositionLocalProvider(LocalDensity provides largeText, content = content)
        }
    }

    private fun showSettings() {
        val viewModel = SettingsViewModel(
            settings, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), release
        )
        show { SettingsScreen(onNavigateBack = {}, onBodyMeasurements = { body++ }, viewModel = viewModel) }
    }

    @Test
    fun `advanced settings are closed until asked for`() {
        showSettings()
        listOf("Misura del disco esterno", "Lingua della voce", "Allenati con un ritmo").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
        compose.onNodeWithText("Avanzate").performScrollTo().performClick()
        listOf("Misura del disco esterno", "Lingua della voce", "Prova la voce").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }

        compose.onNodeWithText("Inizia e ferma con il tasto volume giù").performScrollTo().performClick()
        coVerify { settings.saveBooleanSetting(SettingsKeys.VOLUME_KEY_START_STOP, true) }
    }

    @Test
    fun `everyday settings are there at once, with one entry for the body and one card for the depths`() {
        showSettings()
        compose.onNodeWithText("Altezza e misure").performClick()
        assertEquals(1, body)
        compose.onNodeWithText("Conto alla rovescia del riposo").performScrollTo().assertIsOn()
        compose.onNodeWithText("Profondità dello squat").performScrollTo().assertIsDisplayed()
        listOf("Back squat", "Front squat", "Squat a corpo libero").forEach {
            compose.onNodeWithText(it, useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun `the height opened from another screen can be left without changing it`() {
        var left = 0
        val viewModel = CalibrationViewModel(calibration)
        show { CalibrationScreen(onCalibrationComplete = {}, onNavigateBack = { left++ }, viewModel = viewModel) }
        compose.onNodeWithText("Altezza").assertIsDisplayed()
        listOf("Ti diamo il benvenuto in Liftr", "Salta per ora").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }

        compose.onNodeWithText("Annulla").performClick()
        compose.onNodeWithContentDescription("Indietro").performClick()
        assertEquals(2, left)
        coVerify(exactly = 0) { calibration.saveCalibration(any(), any()) }
    }

    @Test
    fun `the height asked at the first start can only be skipped`() {
        show { CalibrationScreen(onCalibrationComplete = {}, viewModel = CalibrationViewModel(calibration)) }
        compose.onNodeWithText("Ti diamo il benvenuto in Liftr").assertIsDisplayed()
        compose.onNodeWithText("Salta per ora").assertIsDisplayed()
        compose.onAllNodesWithText("Annulla").assertCountEquals(0)
    }

    @Test
    fun `with only a height, the body screen shows it and offers the camera`() {
        val opened = mutableListOf<String>()
        val viewModel = AnthropometricDetailsViewModel(calibration)
        show {
            AnthropometricDetailsScreen(
                onNavigateBack = {},
                onEnterHeight = { opened += "height" },
                onMeasureWithCamera = { opened += "camera" },
                viewModel = viewModel
            )
        }
        compose.onNodeWithText("178 cm").performClick()
        compose.onNodeWithText("Misura con la fotocamera").performClick()
        assertEquals(listOf("height", "camera"), opened)
    }
}
