package com.liftr.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParseTargetRepsTest {
    @Test
    fun `whole numbers from 1 up are targets`() {
        assertEquals(1, parseTargetReps("1"))
        assertEquals(12, parseTargetReps(" 12 "))
    }

    @Test
    fun `everything else is no target`() {
        for (text in listOf("", " ", "0", "-5", "+5", "5.5", "5,", "abc", "99999999999")) {
            assertNull(text, parseTargetReps(text))
        }
    }
}
