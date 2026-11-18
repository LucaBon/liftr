package com.liftr.domain.util

import com.liftr.domain.error.LiftrError
import kotlin.coroutines.cancellation.CancellationException

/**
 * Maps the error of a Result to a different error type.
 *
 * If the Result is successful, it remains unchanged.
 * If the Result is a failure, the error is transformed using the provided function.
 *
 * Coroutine cancellation is rethrown rather than mapped: `runCatching` captures
 * [CancellationException] like any other throwable, and converting it into a
 * domain error would report a cancelled operation as a genuine failure while
 * leaving the parent coroutine believing it was never cancelled.
 *
 * @param transform Function to transform the error
 * @return Result with transformed error
 */
fun <T> Result<T>.mapError(
    transform: (Throwable) -> LiftrError
): Result<T> {
    return when {
        isSuccess -> this
        else -> {
            val error = exceptionOrNull()!!
            if (error is CancellationException) throw error
            Result.failure(transform(error))
        }
    }
}

/**
 * Chains a Result-returning transformation on a successful Result.
 *
 * If the Result is successful, applies the transformation.
 * If the Result is a failure, returns the failure unchanged.
 *
 * Anything [transform] throws becomes a failure, except [CancellationException],
 * which is rethrown (same reasoning as [mapError]).
 *
 * @param transform Function to transform the success value into a new Result
 * @return Result of the transformation or original failure
 */
inline fun <T, R> Result<T>.flatMap(
    transform: (T) -> Result<R>
): Result<R> {
    return when {
        isSuccess -> try {
            transform(getOrThrow())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
        else -> Result.failure(exceptionOrNull()!!)
    }
}

/**
 * Performs an action on a LiftrError if the Result is a failure.
 *
 * This is useful for logging or handling specific error types without
 * affecting the Result itself.
 *
 * @param action Function to execute on the error
 * @return The original Result unchanged
 */
fun <T> Result<T>.onError(
    action: (LiftrError) -> Unit
): Result<T> {
    exceptionOrNull()?.let { error ->
        if (error is LiftrError) {
            action(error)
        }
    }
    return this
}

/**
 * Performs an action on any Throwable if the Result is a failure.
 *
 * This is useful for logging all errors, not just LiftrErrors.
 *
 * @param action Function to execute on the error
 * @return The original Result unchanged
 */
fun <T> Result<T>.onAnyError(
    action: (Throwable) -> Unit
): Result<T> {
    exceptionOrNull()?.let { error ->
        action(error)
    }
    return this
}

/**
 * Returns a default value if the Result is a failure.
 *
 * @param defaultValue The value to return on failure
 * @return The success value or the default value
 */
fun <T> Result<T>.getOrDefault(defaultValue: T): T {
    return getOrElse { defaultValue }
}

/**
 * Converts a nullable value to a Result.
 *
 * @param errorProvider Function to provide an error if the value is null
 * @return Result.success if the value is not null, Result.failure otherwise
 */
fun <T : Any> T?.toResult(errorProvider: () -> LiftrError): Result<T> {
    return if (this != null) {
        Result.success(this)
    } else {
        Result.failure(errorProvider())
    }
}
