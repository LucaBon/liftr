package com.liftr.domain.value

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Documented edge behaviour of the value-object operators: `minus` on a
 * non-negative quantity throws when reversed, `div` never yields a non-finite value.
 */
class ValueObjectArithmeticTest {

    @Test
    fun `subtracting a larger weight behaves as documented`() {
        assertThrows(IllegalArgumentException::class.java) { Kilograms(20f) - Kilograms(50f) }
        assertThrows(IllegalArgumentException::class.java) { Meters(1f) - Meters(2f) }
        assertThrows(IllegalArgumentException::class.java) { Watts(10f) - Watts(30f) }
        assertThrows(IllegalArgumentException::class.java) { Joules(10f) - Joules(30f) }
        assertThrows(IllegalArgumentException::class.java) { RepCount(2) - RepCount(5) }
        assertThrows(IllegalArgumentException::class.java) { Percentage(10f) - Percentage(30f) }
    }

    @Test
    fun `subtracting a smaller or equal weight is the plain difference`() {
        assertEquals(30f, (Kilograms(50f) - Kilograms(20f)).value, 0f)
        assertEquals(0f, (Kilograms(50f) - Kilograms(50f)).value, 0f)
    }

    @Test
    fun `signed velocity subtraction may go negative`() {
        assertEquals(-1f, (MetersPerSecond(1f) - MetersPerSecond(2f)).value, 0f)
    }

    @Test
    fun `div by zero never yields a non-finite value object`() {
        assertThrows(IllegalArgumentException::class.java) { Kilograms(10f) / 0f }
        assertThrows(IllegalArgumentException::class.java) { Kilograms(0f) / 0f }
        assertThrows(IllegalArgumentException::class.java) { Meters(10f) / 0f }
        assertThrows(IllegalArgumentException::class.java) { MetersPerSecond(-1f) / 0f }
        assertThrows(IllegalArgumentException::class.java) { Watts(10f) / 0f }
        assertThrows(IllegalArgumentException::class.java) { Joules(10f) / 0f }
        assertThrows(IllegalArgumentException::class.java) { Percentage(10f) / 0f }
    }

    @Test
    fun `div by NaN or an overflowing divisor is rejected too`() {
        assertThrows(IllegalArgumentException::class.java) { Kilograms(10f) / Float.NaN }
        assertThrows(IllegalArgumentException::class.java) { Meters(Float.MAX_VALUE) / 0.5f }
    }

    @Test
    fun `div by a normal scalar still works`() {
        assertEquals(5f, (Kilograms(10f) / 2f).value, 0f)
        assertEquals(-0.5f, (MetersPerSecond(-1f) / 2f).value, 0f)
    }
}
