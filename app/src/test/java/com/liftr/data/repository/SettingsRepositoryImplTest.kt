package com.liftr.data.repository

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.cash.turbine.test
import com.liftr.domain.error.LiftrError
import com.liftr.domain.logging.Logger
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Integration tests for SettingsRepositoryImpl.
 *
 * Tests the repository layer's integration with DataStore for preferences,
 * including Flow-based data streams and error handling.
 */
class SettingsRepositoryImplTest {

    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var logger: Logger
    private lateinit var repository: SettingsRepositoryImpl

    @Before
    fun setup() {
        dataStore = mockk()
        logger = mockk(relaxed = true)
        repository = SettingsRepositoryImpl(dataStore, logger)
    }

    @Test
    fun `getBooleanSetting should emit value from DataStore`() = runTest {
        // Given
        val key = "test_bool_key"
        val expectedValue = true
        val preferencesKey = booleanPreferencesKey(key)
        val mockPreferences = mockk<Preferences>()

        every { mockPreferences[preferencesKey] } returns expectedValue
        every { dataStore.data } returns flowOf(mockPreferences)

        // When
        repository.getBooleanSetting(key, false).test {
            // Then
            val emitted = awaitItem()
            assertEquals(expectedValue, emitted)
            awaitComplete()
        }
    }

    @Test
    fun `saveBooleanSetting should return success when save succeeds`() = runTest {
        // Given
        val key = "test_bool_key"
        val value = true
        val mockResult = mockk<Preferences>()

        coEvery {
            dataStore.updateData(any())
        } returns mockResult

        // When
        val result = repository.saveBooleanSetting(key, value)

        // Then
        assertTrue(result.isSuccess)
        coVerify { dataStore.updateData(any()) }
    }

    @Test
    fun `getFloatSetting should emit value from DataStore`() = runTest {
        // Given
        val key = "test_float_key"
        val expectedValue = 123.45f
        val preferencesKey = floatPreferencesKey(key)
        val mockPreferences = mockk<Preferences>()

        every { mockPreferences[preferencesKey] } returns expectedValue
        every { dataStore.data } returns flowOf(mockPreferences)

        // When
        repository.getFloatSetting(key, 0f).test {
            // Then
            val emitted = awaitItem()
            assertEquals(expectedValue, emitted, 0.01f)
            awaitComplete()
        }
    }

    @Test
    fun `saveFloatSetting should return success when save succeeds`() = runTest {
        // Given
        val key = "test_float_key"
        val value = 456.78f
        val mockResult = mockk<Preferences>()

        coEvery { dataStore.updateData(any()) } returns mockResult

        // When
        val result = repository.saveFloatSetting(key, value)

        // Then
        assertTrue(result.isSuccess)
        coVerify { dataStore.updateData(any()) }
    }

    @Test
    fun `getStringSetting should emit value from DataStore`() = runTest {
        // Given
        val key = "test_string_key"
        val expectedValue = "test value"
        val preferencesKey = stringPreferencesKey(key)
        val mockPreferences = mockk<Preferences>()

        every { mockPreferences[preferencesKey] } returns expectedValue
        every { dataStore.data } returns flowOf(mockPreferences)

        // When
        repository.getStringSetting(key, "").test {
            // Then
            val emitted = awaitItem()
            assertEquals(expectedValue, emitted)
            awaitComplete()
        }
    }

    @Test
    fun `saveStringSetting should return success when save succeeds`() = runTest {
        // Given
        val key = "test_string_key"
        val value = "test value"
        val mockResult = mockk<Preferences>()

        coEvery { dataStore.updateData(any()) } returns mockResult

        // When
        val result = repository.saveStringSetting(key, value)

        // Then
        assertTrue(result.isSuccess)
        coVerify { dataStore.updateData(any()) }
    }

    @Test
    fun `clearAllSettings should return success when clear succeeds`() = runTest {
        // Given
        val mockResult = mockk<Preferences>()
        coEvery { dataStore.updateData(any()) } returns mockResult

        // When
        val result = repository.clearAllSettings()

        // Then
        assertTrue(result.isSuccess)
        coVerify { dataStore.updateData(any()) }
    }

    @Test
    fun `countdown and volume key settings default to 5 seconds and off`() = runTest {
        val prefs = androidx.datastore.preferences.core.emptyPreferences()
        every { dataStore.data } returns flowOf(prefs)

        repository.getFloatSetting(
            com.liftr.domain.repository.SettingsKeys.GET_READY_COUNTDOWN_SECONDS,
            com.liftr.domain.repository.SettingsKeys.DEFAULT_GET_READY_COUNTDOWN_SECONDS.toFloat()
        ).test {
            assertEquals(5f, awaitItem(), 0f)
            awaitComplete()
        }
        repository.getBooleanSetting(
            com.liftr.domain.repository.SettingsKeys.VOLUME_KEY_START_STOP,
            false
        ).test {
            assertEquals(false, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `countdown and volume key settings read back what was stored`() = runTest {
        val prefs = androidx.datastore.preferences.core.mutablePreferencesOf(
            floatPreferencesKey("get_ready_countdown_seconds") to 10f,
            booleanPreferencesKey("volume_key_start_stop") to true
        )
        every { dataStore.data } returns flowOf(prefs)

        repository.getFloatSetting("get_ready_countdown_seconds", 5f).test {
            assertEquals(10f, awaitItem(), 0f)
            awaitComplete()
        }
        repository.getBooleanSetting("volume_key_start_stop", false).test {
            assertEquals(true, awaitItem())
            awaitComplete()
        }
    }
}
