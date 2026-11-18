package com.liftr.domain.value

import kotlin.math.abs

/**
 * Quotient used by every value object's `div`. Dividing by zero or an overflow
 * yields an infinite value; `Kilograms`, `Meters`, `Watts` and `Joules` would
 * accept `+Infinity` (their check is `>= 0`; NaN already fails it), so a
 * non-finite result throws [IllegalArgumentException] for all types.
 */
private fun finiteQuotient(value: Float, scalar: Float): Float {
    val quotient = value / scalar
    require(quotient.isFinite()) { "Division yields a non-finite value: $value / $scalar" }
    return quotient
}

/**
 * Type-safe value object for weight measurements in kilograms.
 *
 * This value class ensures compile-time safety for weight values and
 * prevents accidental mixing of different units or negative weights.
 *
 * `minus` throws [IllegalArgumentException] when the result would be negative (a reversed
 * subtraction is a caller bug); when a signed difference is needed, subtract the `.value`s.
 * `div` throws [IllegalArgumentException] when the quotient is not finite (zero divisor) or
 * negative (negative scalar, through the constructor check). `plus` and `times` can overflow
 * to `+Infinity`, which this type accepts.
 *
 * @property value The weight value in kilograms (must be >= 0)
 * @throws IllegalArgumentException if value is negative
 */
@JvmInline
value class Kilograms(val value: Float) {
    init {
        require(value >= 0) { "Weight cannot be negative: $value" }
    }

    operator fun plus(other: Kilograms) = Kilograms(value + other.value)
    operator fun minus(other: Kilograms) = Kilograms(value - other.value)
    operator fun times(scalar: Float) = Kilograms(value * scalar)
    operator fun div(scalar: Float) = Kilograms(finiteQuotient(value, scalar))
    operator fun compareTo(other: Kilograms): Int = value.compareTo(other.value)
}

/**
 * Type-safe value object for distance measurements in meters.
 *
 * This value class ensures compile-time safety for distance values and
 * prevents accidental mixing of different units or negative distances.
 *
 * `minus` throws [IllegalArgumentException] when the result would be negative (a reversed
 * subtraction is a caller bug); when a signed difference is needed, subtract the `.value`s.
 * `div` throws [IllegalArgumentException] when the quotient is not finite (zero divisor) or
 * negative (negative scalar, through the constructor check). `plus` and `times` can overflow
 * to `+Infinity`, which this type accepts.
 *
 * @property value The distance value in meters (must be >= 0)
 * @throws IllegalArgumentException if value is negative
 */
@JvmInline
value class Meters(val value: Float) {
    init {
        require(value >= 0) { "Distance cannot be negative: $value" }
    }

    operator fun plus(other: Meters) = Meters(value + other.value)
    operator fun minus(other: Meters) = Meters(value - other.value)
    operator fun times(scalar: Float) = Meters(value * scalar)
    operator fun div(scalar: Float) = Meters(finiteQuotient(value, scalar))
    operator fun compareTo(other: Meters): Int = value.compareTo(other.value)
}

/**
 * Type-safe value object for velocity measurements in meters per second.
 *
 * This value class ensures compile-time safety for velocity values and
 * prevents accidental mixing of different units. Unlike distance and weight,
 * velocity can be negative (indicating direction), so `minus` is a plain signed
 * difference. `div` throws [IllegalArgumentException] when the quotient is not finite.
 * `times` by NaN gives NaN; `plus` and `times` can overflow to infinity.
 *
 * @property value The velocity value in meters per second
 */
@JvmInline
value class MetersPerSecond(val value: Float) {
    /**
     * Returns the absolute value of this velocity.
     */
    fun abs() = MetersPerSecond(abs(value))

    operator fun plus(other: MetersPerSecond) = MetersPerSecond(value + other.value)
    operator fun minus(other: MetersPerSecond) = MetersPerSecond(value - other.value)
    operator fun times(scalar: Float) = MetersPerSecond(value * scalar)
    operator fun div(scalar: Float) = MetersPerSecond(finiteQuotient(value, scalar))
    operator fun unaryMinus() = MetersPerSecond(-value)
    operator fun compareTo(other: MetersPerSecond): Int = value.compareTo(other.value)
}

/**
 * Type-safe value object for power measurements in watts.
 *
 * This value class ensures compile-time safety for power values and
 * prevents accidental mixing of different units or negative power values.
 *
 * `minus` throws [IllegalArgumentException] when the result would be negative (a reversed
 * subtraction is a caller bug); when a signed difference is needed, subtract the `.value`s.
 * `div` throws [IllegalArgumentException] when the quotient is not finite (zero divisor) or
 * negative (negative scalar, through the constructor check). `plus` and `times` can overflow
 * to `+Infinity`, which this type accepts.
 *
 * @property value The power value in watts (must be >= 0)
 * @throws IllegalArgumentException if value is negative
 */
@JvmInline
value class Watts(val value: Float) {
    init {
        require(value >= 0) { "Power cannot be negative: $value" }
    }

    operator fun plus(other: Watts) = Watts(value + other.value)
    operator fun minus(other: Watts) = Watts(value - other.value)
    operator fun times(scalar: Float) = Watts(value * scalar)
    operator fun div(scalar: Float) = Watts(finiteQuotient(value, scalar))
    operator fun compareTo(other: Watts): Int = value.compareTo(other.value)
}

/**
 * Type-safe value object for energy measurements in joules.
 *
 * This value class ensures compile-time safety for energy values and
 * prevents accidental mixing of different units or negative energy values.
 *
 * `minus` throws [IllegalArgumentException] when the result would be negative (a reversed
 * subtraction is a caller bug); when a signed difference is needed, subtract the `.value`s.
 * `div` throws [IllegalArgumentException] when the quotient is not finite (zero divisor) or
 * negative (negative scalar, through the constructor check). `plus` and `times` can overflow
 * to `+Infinity`, which this type accepts.
 *
 * @property value The energy value in joules (must be >= 0)
 * @throws IllegalArgumentException if value is negative
 */
@JvmInline
value class Joules(val value: Float) {
    init {
        require(value >= 0) { "Energy cannot be negative: $value" }
    }

    operator fun plus(other: Joules) = Joules(value + other.value)
    operator fun minus(other: Joules) = Joules(value - other.value)
    operator fun times(scalar: Float) = Joules(value * scalar)
    operator fun div(scalar: Float) = Joules(finiteQuotient(value, scalar))
    operator fun compareTo(other: Joules): Int = value.compareTo(other.value)
}

/**
 * Type-safe value object for rep count.
 *
 * This value class ensures compile-time safety for rep counts and
 * prevents negative values.
 *
 * `minus` throws [IllegalArgumentException] when the result would be negative, like `dec`
 * at zero; when a signed difference is needed, subtract the `.value`s.
 *
 * @property value The rep count (must be >= 0)
 * @throws IllegalArgumentException if value is negative
 */
@JvmInline
value class RepCount(val value: Int) {
    init {
        require(value >= 0) { "Rep count cannot be negative: $value" }
    }

    operator fun inc() = RepCount(value + 1)
    operator fun dec() = RepCount(value - 1)
    operator fun plus(other: RepCount) = RepCount(value + other.value)
    operator fun minus(other: RepCount) = RepCount(value - other.value)
    operator fun compareTo(other: RepCount): Int = value.compareTo(other.value)
}

/**
 * Type-safe value object for percentage values.
 *
 * This value class ensures compile-time safety for percentage values and
 * enforces that values are within the valid 0-100 range.
 *
 * `minus` throws [IllegalArgumentException] when the result would be negative; when a signed
 * difference is needed, subtract the `.value`s. `plus`, `times` and `div` throw when the result
 * leaves 0-100 (`div` also on a zero divisor).
 *
 * @property value The percentage value (must be in range 0-100)
 * @throws IllegalArgumentException if value is outside 0-100 range
 */
@JvmInline
value class Percentage(val value: Float) {
    init {
        require(value in 0f..100f) { "Percentage must be 0-100: $value" }
    }

    operator fun plus(other: Percentage) = Percentage(value + other.value)
    operator fun minus(other: Percentage) = Percentage(value - other.value)
    operator fun times(scalar: Float) = Percentage(value * scalar)
    operator fun div(scalar: Float) = Percentage(finiteQuotient(value, scalar))
    operator fun compareTo(other: Percentage): Int = value.compareTo(other.value)
}
