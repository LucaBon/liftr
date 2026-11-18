package com.liftr.data.local.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The repo has no instrumented tests, so each migration is checked as SQL against the exported
 * schemas: its ALTER TABLE statements must add exactly the columns (name, type, nullability)
 * that the next schema has over the previous one, in every table, and change nothing else.
 */
@RunWith(Parameterized::class)
class MigrationSchemaParityTest(private val from: Int, private val to: Int, private val migration: Migration) {

    private data class Column(val type: String, val notNull: Boolean)

    private fun tables(version: Int): Map<String, Map<String, Column>> {
        val text = File("schemas/com.liftr.data.local.database.LiftDatabase/$version.json").readText()
        val entities = Json.parseToJsonElement(text).jsonObject.getValue("database")
            .jsonObject.getValue("entities").jsonArray
        return entities.associate { entity ->
            val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
            table to entity.jsonObject.getValue("fields").jsonArray.associate { field ->
                val f = field.jsonObject
                f.getValue("columnName").jsonPrimitive.content to
                    Column(f.getValue("affinity").jsonPrimitive.content, f.getValue("notNull").jsonPrimitive.boolean)
            }
        }
    }

    private val alter = Regex(
        """ALTER TABLE (\w+) ADD COLUMN (\w+) (INTEGER|TEXT|REAL|BLOB)( NOT NULL)?( DEFAULT .+)?""",
        RegexOption.IGNORE_CASE
    )

    @Test
    fun `migration N to N+1 adds exactly the columns the schema adds`() {
        val statements = mutableListOf<String>()
        val db = mockk<SupportSQLiteDatabase>()
        val sql = slot<String>()
        every { db.execSQL(capture(sql)) } answers { statements += sql.captured }

        migration.migrate(db)

        assertEquals(from, migration.startVersion)
        assertEquals(to, migration.endVersion)

        val before = tables(from)
        val after = tables(to)
        assertEquals("ALTER-only migrations never add or drop tables", before.keys, after.keys)

        val migrated = statements.map { statement ->
            val m = alter.matchEntire(statement.trim()) ?: throw AssertionError("not an ADD COLUMN statement: $statement")
            val notNull = m.groupValues[4].isNotEmpty()
            if (notNull) assertTrue("NOT NULL column needs a DEFAULT: $statement", m.groupValues[5].isNotEmpty())
            Triple(m.groupValues[1], m.groupValues[2], Column(m.groupValues[3].uppercase(), notNull))
        }
        assertEquals("a column is added twice", migrated.size, migrated.map { it.first to it.second }.toSet().size)

        val expected = after.flatMap { (table, cols) ->
            cols.filterKeys { it !in before.getValue(table) }.map { (name, col) -> Triple(table, name, col) }
        }
        assertEquals(expected.toSet(), migrated.toSet())

        before.forEach { (table, cols) ->
            cols.forEach { (name, col) ->
                assertEquals("column $table.$name changed", col, after.getValue(table)[name])
            }
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0} to {1}")
        fun cases(): List<Array<Any>> =
            LiftDatabase.ALL_MIGRATIONS.filter { it.startVersion >= 3 }.map { arrayOf(it.startVersion, it.endVersion, it) }
    }
}
