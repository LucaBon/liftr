package com.liftr.testing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.liftr.LiftrApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import timber.log.Timber

/**
 * Robolectric tests must run with a plain Application: the real `LiftrApplication.onCreate`
 * plants a `Timber.DebugTree` and starts the retention sweep, and a planted tree stays in
 * Timber's process-global forest for the rest of the test JVM. Deliberately has no
 * `@Config(application = ...)`, so it sees the project default from `robolectric.properties`.
 */
@RunWith(RobolectricTestRunner::class)
class RobolectricPlainApplicationTest {

    @Before
    fun startsWithAnEmptyForest() {
        assertEquals("a Timber tree is planted when the test starts", 0, Timber.treeCount)
    }

    @Test
    fun `the application is not LiftrApplication`() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(app is LiftrApplication)
    }

    @Test
    fun `the forest is still empty inside the test`() {
        assertEquals(0, Timber.treeCount)
    }
}
