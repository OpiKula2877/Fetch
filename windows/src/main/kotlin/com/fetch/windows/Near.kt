package com.fetch.windows

import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/** Whether one of the windows Java knows is the active one. Between two of them there is a moment without any. */
internal fun activeWindow(): Flow<Boolean> = callbackFlow {
    val all = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    val heard = PropertyChangeListener { trySend(it.newValue != null) }
    all.addPropertyChangeListener("activeWindow", heard)
    trySend(all.activeWindow != null)
    awaitClose { all.removePropertyChangeListener("activeWindow", heard) }
}

/** Whether the user is in Fetch, whichever window that is. [ours] asks Windows, which also knows the windows it drew for us. */
internal fun near(active: Flow<Boolean>, ours: () -> Boolean): Flow<Boolean> = active.transformLatest { on ->
    if (!on) { delay(250); while (ours()) delay(400) }
    emit(on)
}.distinctUntilChanged()
