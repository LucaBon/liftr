package com.liftr.vision.pose

import com.liftr.domain.logging.Logger
import com.liftr.vision.pose.LandmarkerHost.Companion.MIN_LANDMARKER_LIFETIME_MS
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class LandmarkerHostTest {

    private val events = Collections.synchronizedList(mutableListOf<String>())
    private val threads = Collections.synchronizedSet(mutableSetOf<String>())
    private val live = AtomicInteger(0)
    private val maxLive = AtomicInteger(0)
    private val creations = AtomicInteger(0)
    private val now = AtomicLong(0)
    private val sleeps = Collections.synchronizedList(mutableListOf<Long>())
    private val eventsAtSleep = Collections.synchronizedList(mutableListOf<List<String>>())
    private val generations = Collections.synchronizedMap(mutableMapOf<String, Int>())
    private val frameThread = ThreadFactory { Thread(it, "frame-thread") }
    private val executor = Executors.newSingleThreadExecutor(frameThread)
    private val logger = mockk<Logger>(relaxed = true)

    private inner class FakeLandmarker(val model: String) : AutoCloseable {
        override fun close() {
            threads += Thread.currentThread().name
            events += "close $model"
            live.decrementAndGet()
        }
    }

    private var failModels = emptySet<String>()
    private var duringCreate: (String) -> Unit = {}
    private var hook: () -> Unit = {}

    private fun host(initial: String = "full") = LandmarkerHost(
        executor = executor,
        logger = logger,
        initialModel = initial,
        clockMs = { now.get() },
        sleeper = { ms ->
            sleeps += ms
            eventsAtSleep += events.toList()
            now.addAndGet(ms)
        },
        beforeSubmit = { hook() }
    ) { model, generation ->
        threads += Thread.currentThread().name
        creations.incrementAndGet()
        events += "create $model"
        generations[model] = generation
        duringCreate(model)
        if (model in failModels) return@LandmarkerHost null
        maxLive.accumulateAndGet(live.incrementAndGet()) { a, b -> maxOf(a, b) }
        FakeLandmarker(model)
    }

    /** Waits until everything queued on the frame thread so far has run. */
    private fun drain() {
        executor.submit {}.get()
        // A task can schedule a follow-up: wait for that too.
        executor.submit {}.get()
    }

    /** A host whose first landmarker exists and is old enough to be closed at once. */
    private fun agedHost(initial: String = "full"): LandmarkerHost<FakeLandmarker> {
        val host = host(initial)
        host.run { }
        drain()
        now.addAndGet(MIN_LANDMARKER_LIFETIME_MS)
        return host
    }

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun `a model switch requested from another thread is applied on the frame thread`() {
        val host = agedHost()
        assertEquals("full", host.run { it.model })

        val requester = Thread { host.requestModel("heavy") }
        requester.name = "main-like"
        requester.start()
        requester.join()
        drain()
        assertEquals("the old landmarker is closed eagerly, nothing is created", 1, creations.get())

        assertNull(host.run { it.model })
        drain()
        assertEquals("heavy", host.run { it.model })
        assertEquals(setOf("frame-thread"), threads.toSet())
        assertEquals(listOf("create full", "close full", "create heavy"), events.toList())
    }

    @Test
    fun `failed lazy creation reports pose detection unavailable`() {
        failModels = setOf("full")
        val host = host("full")
        assertTrue(host.available.value)
        assertNull(host.run { it.model })
        drain()
        assertFalse(host.available.value)

        repeat(5) { assertNull(host.run { it.model }) }
        drain()
        assertEquals("a failed model is not retried on every frame", 1, creations.get())

        host.requestModel("heavy")
        host.run { it.model }
        drain()
        assertTrue(host.available.value)
        assertEquals("heavy", host.run { it.model })
    }

    @Test
    fun `a failed model is tried again after the request changed away and back`() {
        failModels = setOf("heavy")
        val host = host("heavy")
        host.run { }
        drain()
        assertFalse(host.available.value)
        assertEquals(1, creations.get())

        host.requestModel("full") // no frame follows: nothing is created
        assertTrue("availability is back while no attempt is failing", host.available.value)
        host.requestModel("heavy")
        assertTrue(host.available.value)
        repeat(3) { host.run { } }
        drain()

        assertEquals("one more attempt, not one per frame", 2, creations.get())
        assertFalse("it failed again", host.available.value)
        repeat(3) { host.run { } }
        drain()
        assertEquals(2, creations.get())
    }

    @Test
    fun `a failed creation of an abandoned model does not flip availability`() {
        val creating = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        failModels = setOf("heavy")
        duringCreate = {
            creating.countDown()
            proceed.await()
        }
        val host = host("heavy")
        host.run { }
        assertTrue(creating.await(2, TimeUnit.SECONDS))
        host.requestModel("full")
        proceed.countDown()
        drain()

        assertTrue(host.available.value)
        assertEquals(listOf("create heavy"), events.toList())
    }

    @Test
    fun `a switch closes the old landmarker before creating the new one`() {
        val host = agedHost()
        host.requestModel("heavy")
        drain() // the eager close; a frame arriving before it would be skipped
        host.run { }
        drain()
        now.addAndGet(MIN_LANDMARKER_LIFETIME_MS)
        host.requestModel("full")
        drain()
        host.run { }
        drain()
        assertEquals(
            listOf("create full", "close full", "create heavy", "close heavy", "create full"),
            events.toList()
        )
        assertEquals(1, maxLive.get())
    }

    @Test
    fun `two switches in a row with no frames close once and create nothing`() {
        val host = agedHost()
        host.requestModel("heavy")
        host.requestModel("other")
        drain()
        assertEquals(listOf("create full", "close full"), events.toList())
        assertEquals("other", host.currentModel)
        assertEquals(0, live.get())
    }

    @Test
    fun `a switch with no frames closes the old landmarker and the next frame creates the new one once`() {
        val host = agedHost()
        host.requestModel("heavy")
        drain()
        assertEquals(listOf("create full", "close full"), events.toList())

        repeat(3) { host.run { } }
        drain()
        repeat(3) { host.run { } }
        drain()
        assertEquals(listOf("create full", "close full", "create heavy"), events.toList())
        assertEquals("heavy", host.run { it.model })
    }

    @Test
    fun `a switch right after creation closes the old landmarker only after the minimum lifetime`() {
        val host = host("full")
        host.run { }
        drain()
        host.requestModel("heavy")
        drain()

        assertEquals(listOf(MIN_LANDMARKER_LIFETIME_MS), sleeps.toList())
        assertEquals("waited before closing", listOf(listOf("create full")), eventsAtSleep.toList())
        assertEquals(listOf("create full", "close full"), events.toList())
    }

    @Test
    fun `an old enough landmarker is closed without waiting`() {
        val host = agedHost()
        host.requestModel("heavy")
        drain()
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun `close right after creation closes only after the minimum lifetime`() {
        val host = host("full")
        host.run { }
        drain()
        now.addAndGet(300)
        host.close()

        assertEquals(listOf(MIN_LANDMARKER_LIFETIME_MS - 300), sleeps.toList())
        assertEquals(listOf(listOf("create full")), eventsAtSleep.toList())
        assertEquals(listOf("create full", "close full"), events.toList())
    }

    @Test
    fun `frames get null without blocking while a close waits for the minimum lifetime`() {
        val sleeping = CountDownLatch(1)
        val release = CountDownLatch(1)
        val host = LandmarkerHost(
            executor = executor,
            logger = logger,
            initialModel = "full",
            clockMs = { now.get() },
            sleeper = {
                sleeping.countDown()
                release.await()
            }
        ) { model, _ -> FakeLandmarker(model).also { live.incrementAndGet() } }
        host.run { }
        drain()
        host.requestModel("heavy")
        assertTrue(sleeping.await(2, TimeUnit.SECONDS))

        val caller = Thread { assertNull(host.run { it.model }) }
        caller.start()
        caller.join(2_000)
        assertFalse("a frame must not queue behind the waiting close", caller.isAlive)
        release.countDown()
        drain()
    }

    @Test
    fun `a frame does not queue behind a scheduled setup even when the model matches again`() {
        val host = agedHost()
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        executor.execute {
            blocked.countDown()
            release.await()
        }
        assertTrue(blocked.await(2, TimeUnit.SECONDS))
        host.requestModel("heavy") // schedules a close behind the running task
        host.requestModel("full") // the wanted model is the live one again

        val caller = Thread { assertNull(host.run { it.model }) }
        caller.start()
        caller.join(2_000)
        val stuck = caller.isAlive
        release.countDown()
        drain()
        assertFalse("a frame must not wait behind a queued setup", stuck)
        assertEquals(listOf("create full"), events.toList())
    }

    @Test
    fun `a request that changed during creation drops the new landmarker`() {
        val creating = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        duringCreate = { model ->
            if (model == "full") {
                creating.countDown()
                proceed.await()
            }
        }
        val host = host("full")
        host.run { } // schedules the creation of "full"
        assertTrue(creating.await(2, TimeUnit.SECONDS))
        host.requestModel("heavy")
        proceed.countDown()
        drain()

        assertEquals(listOf("create full", "close full"), events.toList())
        assertEquals("it was not old enough to close at once", listOf(MIN_LANDMARKER_LIFETIME_MS), sleeps.toList())
        assertEquals(0, live.get())
        assertNull(host.run { it.model })
        drain()
        assertEquals("heavy", host.run { it.model })
        assertEquals(1, maxLive.get())
    }

    @Test
    fun `close while a creation is running closes the new landmarker and later frames get nothing`() {
        val creating = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        duringCreate = {
            creating.countDown()
            proceed.await()
        }
        val host = host("full")
        host.run { }
        assertTrue(creating.await(2, TimeUnit.SECONDS))
        val closer = Thread { host.close() }
        closer.start()
        Thread.sleep(100) // close() marks the host closed at once, then queues behind the creation
        proceed.countDown()
        closer.join(5_000)

        assertEquals(listOf("create full", "close full"), events.toList())
        assertEquals(0, live.get())
        assertNull(host.run { it.model })
    }

    @Test
    fun `a frame submitted for a model that was switched away is not run`() {
        val host = agedHost()
        var fired = false
        hook = {
            if (!fired) {
                fired = true
                // Between the readiness check and the submit: full is replaced by heavy.
                host.requestModel("heavy")
                drain()
                host.run { }
                drain()
            }
        }
        var ran = false
        assertNull(host.run { ran = true })
        assertFalse(ran)
        assertEquals(listOf("create full", "close full", "create heavy"), events.toList())
        assertEquals("heavy", host.run { it.model })
    }

    @Test
    fun `an interrupted caller waits for its frame to finish and keeps the interrupt`() {
        val host = agedHost()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        var finished = false
        var result: String? = null
        var finishedBeforeReturn = false
        var interruptKept = false
        val caller = Thread {
            result = host.run {
                started.countDown()
                release.await()
                finished = true
                "done"
            }
            finishedBeforeReturn = finished
            interruptKept = Thread.currentThread().isInterrupted
        }
        caller.start()
        assertTrue(started.await(2, TimeUnit.SECONDS))
        caller.interrupt()
        Thread.sleep(100)
        assertTrue("still waiting for the frame", caller.isAlive)
        release.countDown()
        caller.join(5_000)

        assertEquals("done", result)
        assertTrue(finishedBeforeReturn)
        assertTrue(interruptKept)
    }

    @Test
    fun `results of a closed or replaced landmarker stop counting`() {
        val host = agedHost()
        val first = generations.getValue("full")
        assertTrue(host.isCurrent(first))

        host.requestModel("heavy")
        drain()
        assertFalse(host.isCurrent(first))

        host.run { }
        drain()
        val second = generations.getValue("heavy")
        assertTrue(second != first)
        assertTrue(host.isCurrent(second))
        assertFalse(host.isCurrent(first))
    }

    @Test
    fun `concurrent detect and switch calls never create two landmarkers`() {
        val host = host("full")
        val start = CountDownLatch(1)
        val workers = (0 until 4).map { id ->
            Thread {
                start.await()
                repeat(300) { i ->
                    if (id == 0) host.requestModel(if (i % 2 == 0) "heavy" else "full")
                    host.run { it.model }
                }
            }.also { it.start() }
        }
        start.countDown()
        workers.forEach { it.join() }
        drain()
        host.run { }
        drain()
        assertEquals(1, maxLive.get())
        assertEquals(setOf("frame-thread"), threads.toSet())
    }

    @Test
    fun `close closes the landmarker on the frame thread and later frames get nothing`() {
        val host = agedHost()
        host.close()
        assertEquals(listOf("create full", "close full"), events.toList())
        assertEquals(setOf("frame-thread"), threads.toSet())
        assertNull(host.run { it.model })
        assertEquals(0, live.get())
    }
}
