package com.liftr.service

/**
 * Bookkeeping of [VideoAnalysisService]'s queue, kept free of Android so the stop
 * rules can be tested: which request runs, which wait, how many are pending, and the
 * newest start id the service has been given.
 *
 * The stop id returned when the queue drains is the newest start id seen: the system
 * refuses stopSelf(id) while a newer start is outstanding (one recorded but not yet
 * delivered to onStartCommand), and honours it otherwise, including after a refused
 * start that carried the newest id.
 */
internal class AnalysisQueue {
    private val queued = ArrayDeque<AnalysisTicket>()
    private var running: AnalysisTicket? = null
    private var lastStartId = 0

    /** How many requests have begun: the running one carries this number, the first is 1. */
    @get:Synchronized
    var runIndex = 0L
        private set

    /** Requests accepted and not yet finished, the running one included. */
    @get:Synchronized
    var pending = 0
        private set

    @Synchronized
    fun noteStart(startId: Int) {
        if (startId > lastStartId) lastStartId = startId
    }

    /** A start whose request entered the queue. */
    @Synchronized
    fun accept(startId: Int, ticket: AnalysisTicket) {
        noteStart(startId)
        queued.addLast(ticket)
        pending++
    }

    /** A start that ran no analysis. Returns the id to stop the service with if nothing is pending. */
    @Synchronized
    fun refuse(startId: Int): Int? {
        noteStart(startId)
        return if (pending == 0) lastStartId else null
    }

    /** An accepted request that could not be handed to the worker after all. Same return as [refuse]. */
    @Synchronized
    fun withdraw(ticket: AnalysisTicket): Int? {
        if (queued.remove(ticket)) pending--
        return if (pending == 0) lastStartId else null
    }

    /** The worker took [ticket] from the queue and starts it. */
    @Synchronized
    fun begin(ticket: AnalysisTicket) {
        queued.remove(ticket)
        running = ticket
        runIndex++
    }

    @Synchronized
    fun isRunning(ticket: AnalysisTicket): Boolean = running === ticket

    /** Whether any request is running: notifications are posted only while one is. */
    val hasRunning: Boolean
        @Synchronized get() = running != null

    /**
     * The running request is over. Returns the id to stop the service with, or null while
     * work remains or when [failAll] already ended everything.
     */
    @Synchronized
    fun finishRunning(): Int? {
        if (running == null) return null
        running = null
        pending--
        return if (pending == 0) lastStartId else null
    }

    /**
     * Ends the running and every queued request with an error, once, and empties the queue.
     * Returns the tickets this call ended.
     */
    fun failAll(message: String): List<AnalysisTicket> {
        // Results are delivered after the lock is released: a collector may resume inline.
        val open = synchronized(this) {
            val tickets = listOfNotNull(running) + queued
            running = null
            queued.clear()
            pending = 0
            tickets
        }
        return failOpenTickets(open, message)
    }
}
