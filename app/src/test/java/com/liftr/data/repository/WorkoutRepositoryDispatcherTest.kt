package com.liftr.data.repository

import com.liftr.data.local.database.LiftDatabase
import com.liftr.data.local.database.dao.RepDao
import com.liftr.data.local.database.dao.SetDao
import com.liftr.data.local.database.dao.WorkoutDao
import com.liftr.data.local.database.entities.SetEntity
import com.liftr.data.local.database.entities.WorkoutEntity
import com.liftr.data.mapper.RepMapper
import com.liftr.data.mapper.SetMapper
import com.liftr.data.mapper.WorkoutMapper
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** The DB-to-domain loading of the list flows runs on the injected dispatcher, not the collector's. */
class WorkoutRepositoryDispatcherTest {

    @Test
    fun `summaries and latest workout are loaded on the injected dispatcher`() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "mapping-test-thread") }
        val threads = CopyOnWriteArrayList<String>()
        val workoutDao = mockk<WorkoutDao>()
        val setDao = mockk<SetDao>()
        val repDao = mockk<RepDao>()
        val entity = WorkoutEntity(id = 1, date = 5L, duration = 1L)
        every { workoutDao.getAllWorkouts() } returns flowOf(listOf(entity))
        every { workoutDao.observeLatestWorkout() } returns flowOf(entity)
        val noSets = {
            threads += Thread.currentThread().name
            emptyList<SetEntity>()
        }
        coEvery { setDao.getAllSetsSync() } coAnswers { noSets() }
        coEvery { setDao.getSetsForWorkoutSync(1) } coAnswers { noSets() }
        coEvery { repDao.getRepSummaries() } returns emptyList()
        val repository = WorkoutRepositoryImpl(
            database = mockk<LiftDatabase>(relaxed = true), workoutDao = workoutDao, setDao = setDao, repDao = repDao,
            mapper = WorkoutMapper(), setMapper = SetMapper(), repMapper = RepMapper(), logger = mockk(relaxed = true),
            mappingDispatcher = executor.asCoroutineDispatcher()
        )

        try {
            assertEquals(1, repository.getWorkoutSummaries().first().size)
            assertEquals(1L, repository.getLatestWorkout().first()?.id)
        } finally {
            executor.shutdown()
        }

        // The coroutine debug agent appends " @coroutine#n" to the thread name.
        assertEquals(listOf(true, true), threads.map { it.startsWith("mapping-test-thread") })
    }
}
