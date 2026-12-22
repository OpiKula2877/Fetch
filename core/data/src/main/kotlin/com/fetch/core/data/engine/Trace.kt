package com.fetch.core.data.engine

import android.util.Log

/** Protocol trace for debugging delivery. Metadata only: never message content or keys. */
internal inline fun trace(msg: () -> String) {
    if (Log.isLoggable("FetchEngine", Log.DEBUG) || EngineTrace.enabled) Log.d("FetchEngine", msg())
}

object EngineTrace {
    @Volatile var enabled = false
}
