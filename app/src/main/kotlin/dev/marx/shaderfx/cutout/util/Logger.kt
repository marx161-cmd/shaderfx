package dev.marx.shaderfx.cutout.util

import android.util.Log

// Ported from hxreborn/punch-hole-download-progress (GPL-3.0); logs to logcat under ShaderFx/cutout.
object Logger {
    @PublishedApi
    internal const val TAG = "ShaderFx"

    @Volatile
    @PublishedApi
    internal var verboseEnabled = false

    fun log(
        message: String,
        throwable: Throwable? = null,
    ) {
        if (throwable != null) Log.e(TAG, "cutout: $message", throwable) else Log.i(TAG, "cutout: $message")
    }

    inline fun logDebug(message: () -> String) {
        if (!verboseEnabled) return
        Log.d(TAG, "cutout: " + message())
    }
}

fun log(
    message: String,
    throwable: Throwable? = null,
): Unit = Logger.log(message, throwable)

inline fun logDebug(message: () -> String): Unit = Logger.logDebug(message)
