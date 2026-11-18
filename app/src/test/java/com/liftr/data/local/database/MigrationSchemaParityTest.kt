package com.liftr.data.local.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
 * schemas: its ALTER TABLE statements must add exactly the columns (name, type, nullability,
 * default) that the next schema has over the previous one, in every table. Primary keys, foreign
 * keys and indices must be identical between the two schemas, except for indices the migration
 * creates with CREATE INDEX.
 */
@RunWith(Parameterized::class)
class MigrationSchemaParityTest(private val from: Int, private val to: Int, private val migration: Migration) {

    private data class Column(val type: String, val notNull: Boolean, val default: String?)

    private data class Structure(val primaryKey: String, val foreignKeys: Set<String>, val indices: Map<String, String>)

    private fun entities(version: Int): JsonArray {
        val text = File("schemas/com.liftr.data.local.database.LiftDatabase/$version.json").readText()
        return Json.parseToJsonElement(text).jsonObject.getValue("database").jsonObject.getValue("entities").jsonArray
    }

    private fun structures(version: Int): Map<String, Structure> = entities(version).associate { entity ->
        val e = entity.jsonObject
        e.getValue("tableName").jsonPrimitive.content to Structure(
            primaryKey = e.getValue("primaryKey").toString(),
            foreignKeys = e.getValue("foreignKeys").jsonArray.map { it.toString() }.toSet(),
            indices = e.getValue("indices").jsonArray.associate {
                it.jsonObject.getValue("name").jsonPrimitive.content to
                    "${it.jsonObject.getValue("unique")}:${it.jsonObject.getValue("columnNames")}"
            }
        )
    }

    private fun tables(version: Int): Map<String, Map<String, Column>> = entities(version).associate { entity ->
        val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
        table to entity.jsonObject.getValue("fields").jsonArray.associate { field ->
            val f = field.jsonObject
            f.getValue("columnName").jsonPrimitive.content to Column(
                f.getValue("affinity").jsonPrimitive.content,
                f.getValue("notNull").jsonPrimitive.boolean,
                f["defaultValue"]?.jsonPrimitive?.content?.takeUnless { it.equals("NULL", ignoreCase = true) }
            )
        }
    }

    private val alter = Regex(
        """ALTER TABLE (\w+) ADD COLUMN (\w+) (INTEGER|TEXT|REAL|BLOB)( NOT NULL)?(?: DEFAULT (.+))?""",
        RegexOption.IGNORE_CASE
    )

    private val createIndex = Regex(
        """CREATE (?:UNIQUE )?INDEX (?:IF NOT EXISTS )?`?(\w+)`? ON `?(\w+)`?.*""",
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

        val indexStatements = statements.mapNotNull { createIndex.matchEntire(it.trim()) }
        val createdIndices = indexStatements.map { it.groupValues[2] to it.groupValues[1] }.toSet()

        val migrated = statements.filter { createIndex.matchEntire(it.trim()) == null }.map { statement ->
            val m = alter.matchEntire(statement.trim()) ?: throw AssertionError("not an ADD COLUMN statement: $statement")
            val notNull = m.groupValues[4].isNotEmpty()
            val default = m.groupValues[5].takeUnless { it.isEmpty() || it.equals("NULL", ignoreCase = true) }
            if (notNull) assertTrue("NOT NULL column needs a DEFAULT: $statement", m.groupValues[5].isNotEmpty())
            Triple(m.groupValues[1], m.groupValues[2], Column(m.groupValues[3].uppercase(), notNull, default))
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

        val structureBefore = structures(from)
        structures(to).forEach { (table, now) ->
            val old = structureBefore.getValue(table)
            assertEquals("primary key of $table changed", old.primaryKey, now.primaryKey)
            assertEquals("foreign keys of $table changed", old.foreignKeys, now.foreignKeys)
            assertEquals("existing indices of $table changed", old.indices, now.indices.filterKeys { it in old.indices })
        }
        val newIndices = structures(to).flatMap { (table, now) ->
            val old = structureBefore.getValue(table).indices
            now.indices.keys.filter { it !in old }.map { table to it }
        }
        assertEquals("new indices must be exactly the CREATE INDEX statements", newIndices.toSet(), createdIndices)
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0} to {1}")
        fun cases(): List<Array<Any>> =
            LiftDatabase.ALL_MIGRATIONS.filter { it.startVersion >= 3 }.map { arrayOf(it.startVersion, it.endVersion, it) }
    }
}
