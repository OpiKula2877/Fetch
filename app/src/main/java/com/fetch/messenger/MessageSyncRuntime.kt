package com.fetch.messenger

import java.util.concurrent.atomic.AtomicBoolean

object MessageSyncRuntime {
    private val foreground = AtomicBoolean(false)
    val isForeground: Boolean get() = foreground.get()

    fun setForeground(value: Boolean) {
        foreground.set(value)
    }
}
