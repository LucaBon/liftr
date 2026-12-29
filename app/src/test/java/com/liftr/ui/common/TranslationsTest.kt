package com.liftr.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Compares res/values and res/values-it as files: every text exists in both, with the same arguments. */
class TranslationsTest {

    private data class Entry(val file: String, val forms: Map<String, String>)

    private fun Element.children(tag: String): List<Element> =
        getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }

    private fun entries(folder: String): Map<String, Entry> =
        File("src/main/res/$folder").listFiles { file -> file.name.startsWith("strings") }!!.flatMap { file ->
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            root.children("string").filter { it.getAttribute("translatable") != "false" }
                .map { it.getAttribute("name") to Entry(file.name, mapOf("" to it.textContent)) } +
                root.children("plurals").map { plural ->
                    val forms = plural.children("item").associate { it.getAttribute("quantity") to it.textContent }
                    plural.getAttribute("name") to Entry(file.name, forms)
                }
        }.toMap()

    private val english = entries("values")
    private val italian = entries("values-it")

    /** "%d" counts as "%1$d", so both ways of writing an argument compare equal. */
    private fun arguments(text: String): Set<String> {
        var next = 0
        return Regex("""%(?:(\d+)\$)?([.\d]*[a-z])""").findAll(text.replace("%%", ""))
            .map { "${it.groupValues[1].ifEmpty { "${++next}" }}:${it.groupValues[2]}" }.toSet()
    }

    @Test
    fun `every text is translated, in the file of the same name`() {
        assertTrue(english.size > 400)
        fun files(entries: Map<String, Entry>) = entries.mapValues { it.value.file }.toSortedMap()
        assertEquals(files(english), files(italian))
    }

    @Test
    fun `a translation takes the arguments of the English text`() {
        english.forEach { (name, entry) ->
            val expected = arguments(entry.forms[""] ?: entry.forms.getValue("other"))
            (entry.forms.values + italian.getValue(name).forms.values).forEach { text ->
                assertEquals("$name: $text", expected, arguments(text))
            }
        }
    }

    @Test
    fun `plurals have the forms each language uses`() {
        english.filterValues { "" !in it.forms }.forEach { (name, entry) ->
            assertEquals(name, setOf("one", "other"), entry.forms.keys)
            assertEquals(name, setOf("one", "many", "other"), italian.getValue(name).forms.keys)
        }
    }

    @Test
    fun `no text falls back on gym or lab jargon`() {
        val jargon = Regex("""\b(VBT|TTS|ROM|Ecc|Vel|Haptic|Eccentric\w*|Concentric\w*|Linearity)\b""")
        (english + italian.mapKeys { "it/${it.key}" }).forEach { (name, entry) ->
            val hits = entry.forms.values.flatMap { text -> jargon.findAll(text).map { it.value }.toList() }
            assertEquals(name, emptyList<String>(), hits)
        }
    }
}
