package com.liftr.ui.navigation

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StartDestinationTest {

    @get:Rule
    val compose = createComposeRule()

    private val onboarded = mutableStateOf(true)
    private val calibrated = mutableStateOf(true)
    private var start = ""

    private fun show() = compose.setContent {
        start = rememberStartDestination(onboarded.value, calibrated.value)
    }

    @Test
    fun `replaying the introduction from Settings does not move the start under the open screens`() {
        show()
        compose.runOnIdle { assertEquals(Screen.Home.route, start) }

        onboarded.value = false
        compose.runOnIdle { assertEquals(Screen.Home.route, start) }
    }

    @Test
    fun `the introduction replayed from Settings goes back to Settings`() {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = rememberStartDestination(onboarded.value, calibrated.value)) {
                listOf(Screen.Home, Screen.Settings, Screen.Onboarding).forEach { screen ->
                    composable(screen.route) { Text(screen.route) }
                }
            }
        }
        compose.runOnIdle { nav.navigate(Screen.Settings.route) }
        compose.runOnIdle {
            onboarded.value = false
            nav.navigate(Screen.Onboarding.route)
        }
        compose.runOnIdle {
            assertEquals(Screen.Settings.route, nav.previousBackStackEntry?.destination?.route)
            onboarded.value = true
        }
        compose.runOnIdle { nav.popBackStack() }
        compose.onNodeWithText(Screen.Settings.route).assertExists()
    }

    @Test
    fun `a first start opens the introduction, and stays there while it is completed`() {
        onboarded.value = false
        calibrated.value = false
        show()
        compose.runOnIdle { assertEquals(Screen.Onboarding.route, start) }

        onboarded.value = true
        compose.runOnIdle { assertEquals(Screen.Onboarding.route, start) }
    }

    @Test
    fun `without a height the app opens on it`() {
        calibrated.value = false
        show()
        compose.runOnIdle { assertEquals(Screen.Calibration.route, start) }
    }
}
