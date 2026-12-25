package com.fetch.core.data

import com.fetch.core.model.UpdateState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/** Whether the time to stay quiet, [minutes] from [since], is still running. A [since] in the future means the clock was moved. */
fun quiet(since: Long, minutes: Int, now: Long): Boolean = now - since in 0 until minutes * 60_000L

/**
 * What people get to see of an update. Nothing while it is looked for and loaded: only once it lies here ready, and
 * after "Next time" not before the chosen time is over. Something that went wrong is told only to those who tapped Update.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun shownUpdate(state: Flow<UpdateState>, since: Flow<Long>, minutes: Flow<Int>, now: () -> Long = System::currentTimeMillis): Flow<UpdateState?> =
    combine(state, since, minutes) { s, at, min -> Triple(s, at, min) }.transformLatest { (s, at, min) ->
        when (s) {
            is UpdateState.Installing -> emit(s)
            is UpdateState.Failed -> emit(s.takeUnless { it.silent || it.release == null })
            is UpdateState.Ready -> {
                // In small steps, because a delay stands still while the device sleeps.
                while (quiet(at, min, now())) { emit(null); delay((at + min * 60_000L - now()).coerceIn(1, 20_000)) }
                emit(s)
            }
            else -> emit(null)
        }
    }.distinctUntilChanged()
