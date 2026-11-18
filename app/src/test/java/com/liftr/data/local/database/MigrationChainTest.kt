package com.liftr.data.local.database

import org.junit.Assert.assertEquals
import org.junit.Test

class MigrationChainTest {

    @Test
    fun `migrations form a continuous chain from 1 to LiftDatabase version`() {
        val byStart = LiftDatabase.ALL_MIGRATIONS.groupBy { it.startVersion }
        assertEquals("one migration per start version", LiftDatabase.ALL_MIGRATIONS.size, byStart.size)

        var version = 1
        while (version < LiftDatabase.VERSION) {
            val step = byStart[version]?.single()
                ?: throw AssertionError("no migration starts at version $version")
            assertEquals("migration from $version must end at ${version + 1}", version + 1, step.endVersion)
            version = step.endVersion
        }
        assertEquals(LiftDatabase.VERSION, version)
        assertEquals(LiftDatabase.VERSION - 1, LiftDatabase.ALL_MIGRATIONS.size)
    }
}
