package com.liftr.infrastructure.logging

import com.liftr.domain.logging.Logger
import timber.log.Timber
import javax.inject.Inject

/**
 * Android implementation of the Logger interface.
 *
 * Delegates to Timber. Only debug builds plant a tree, so release emits nothing.
 */
class AndroidLogger @Inject constructor() : Logger {

    override fun d(tag: String, message: String) {
        Timber.tag(tag).d(message)
    }

    override fun i(tag: String, message: String) {
        Timber.tag(tag).i(message)
    }

    override fun w(tag: String, message: String) {
        Timber.tag(tag).w(message)
    }

    override fun e(tag: String, message: String, throwable: Throwable?) {
        if (throwable != null) {
            Timber.tag(tag).e(throwable, message)
        } else {
            Timber.tag(tag).e(message)
        }
    }
}
