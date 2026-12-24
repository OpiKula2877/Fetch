package androidx.activity.compose

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.launch

/** What Escape and the mouse's back button do: the last one that is switched on wins. */
class BackStack {
    private val all = mutableListOf<Entry>()
    class Entry(var on: Boolean, var run: () -> Unit)
    internal fun add(e: Entry) { all += e }
    internal fun remove(e: Entry) { all -= e }
    fun back(): Boolean = all.lastOrNull { it.on }?.let { it.run(); true } ?: false
}

val LocalBackStack = staticCompositionLocalOf { BackStack() }

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val stack = LocalBackStack.current
    val entry = remember { BackStack.Entry(enabled, onBack) }
    entry.on = enabled
    entry.run = onBack
    DisposableEffect(stack) { stack.add(entry); onDispose { stack.remove(entry) } }
}

class Launcher<I>(private val run: (I) -> Unit) { fun launch(input: I) = run(input) }

/** Opens one of Windows' own windows for picking files and hands over what was picked. */
@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): Launcher<I> {
    val latest by rememberUpdatedState(onResult)
    val scope = rememberCoroutineScope()
    return remember { Launcher { input -> scope.launch { latest(contract.ask(input)) } } }
}
