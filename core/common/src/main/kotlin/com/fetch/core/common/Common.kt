package com.fetch.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

interface DispatcherProvider {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}

object DefaultDispatchers : DispatcherProvider {
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default
    override val main: CoroutineDispatcher = Dispatchers.Main
}

fun interface Clock { fun now(): Long }

object SystemClock : Clock { override fun now(): Long = System.currentTimeMillis() }

/** Formats a disappearing-message duration for UI ("off", "30s", "5m", "1h", "1d", "1w"). */
fun formatDuration(seconds: Long): String = when {
    seconds <= 0 -> "off"
    seconds % (7 * 86400) == 0L -> "${seconds / (7 * 86400)}w"
    seconds % 86400 == 0L -> "${seconds / 86400}d"
    seconds % 3600 == 0L -> "${seconds / 3600}h"
    seconds % 60 == 0L -> "${seconds / 60}m"
    else -> "${seconds}s"
}
