package com.fetch.windows

import androidx.activity.compose.BackStack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.Toolkit
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import javax.swing.Timer

/** The inside of the window without a window, so that nobody's mouse or screen is taken. */
@OptIn(ExperimentalTestApi::class)
class Stage(val ui: DesktopComposeUiTest) {
    val remembered = BackStack()
    val goals = MutableStateFlow<Pair<String, Goal>?>(null)
    val keys = Keys()
    val grip = Grip()
    /** Addresses that would have opened in the browser. */
    val opened = mutableListOf<String>()

    /** Everything drawn right now, with whatever lies on top, into `build/shots/<name>.png`. */
    fun shot(name: String) {
        ui.waitForIdle()
        val file = File("windows/build/shots/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(ui.captureToImage().toAwtImage(), "png", file)
    }

    /** Waits in real time while the clock of the animations goes on: the network lives outside of it. */
    fun wait(what: String, seconds: Int = 15, check: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (true) {
            ui.mainClock.advanceTimeBy(64)
            if (check()) return
            if (System.currentTimeMillis() > end) { shot("failed-" + Thread.currentThread().stackTrace.firstOrNull { "Test" in it.className }?.methodName.orEmpty().take(12).filter { it.isLetter() }); throw AssertionError("Waited $seconds s for: $what") }
            pause(30)
        }
    }

    /** Lets [ms] of the animations' time pass. */
    fun rest(ms: Long = 500) = repeat((ms / 48).toInt() + 1) { ui.mainClock.advanceTimeBy(48); pause(10) }

    fun sees(text: String, part: Boolean = false) = ui.onAllNodesWithText(text, substring = part).fetchSemanticsNodes(false).isNotEmpty()
    /** Whether something with this description is there, icons included. */
    fun has(label: String) = ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes(false).isNotEmpty()
    /** Whether the button with this description can be pressed. */
    fun live(label: String) = ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes(false).any { SemanticsProperties.Disabled !in it.config }
    /** Whether anything describes its state with these words, for whoever can't see it. */
    fun told(state: String) = ui.onAllNodes(SemanticsMatcher("state has $state") { state in it.config.getOrNull(SemanticsProperties.StateDescription).orEmpty() }).fetchSemanticsNodes(false).isNotEmpty()
    fun waitText(text: String, part: Boolean = false) = wait("\"$text\"") { sees(text, part) }
    fun click(text: String) { waitText(text); ui.onAllNodesWithText(text).onFirst().performMouseInput { click() }; rest(350) }
    /** Writes into the open chat and presses Enter. */
    fun say(text: String) { write(text); ui.onNodeWithTag("composer_input").performKeyInput { pressKey(Key.Enter) }; rest(300) }
    fun write(text: String) { wait("the message field") { ui.onAllNodesWithTag("composer_input").fetchSemanticsNodes(false).isNotEmpty() }; ui.onNodeWithTag("composer_input").performTextInput(text); rest(150) }
    /** Writes into the field with this hint. */
    fun fill(hint: String, text: String) {
        waitText(hint)
        ui.onAllNodesWithText(hint).onFirst().performMouseInput { click() }; rest(200)
        ui.onAllNodes(hasSetTextAction() and isFocused()).onFirst().performTextInput(text); rest(200)
    }
    /** The mouse to this place, from another one. */
    fun hover(x: Float, y: Float) { ui.onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(x + 5, y)); moveTo(androidx.compose.ui.geometry.Offset(x, y)) }; rest(200) }
    /** Keys of a real keyboard, to whatever has the focus. */
    fun type(keys: List<Key>) { keys.forEach { k -> ui.onAllNodes(isRoot()).onLast().performKeyInput { pressKey(k) } }; rest(300) }
    /** What the picture of the window has at this place, in pixels. */
    fun colourAt(x: Int, y: Int): Int { ui.waitForIdle(); return ui.captureToImage().toAwtImage().getRGB(x, y) and 0xFFFFFF }
    fun escape() { ui.onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.Escape) }; rest(400) }
    fun plus(what: String) { press("Add to message"); click(what) }
    /** The right button on the last such text: the chat comes after the list, which shows the newest message too. */
    fun menu(text: String) { waitText(text); ui.onAllNodesWithText(text).onLast().performMouseInput { rightClick() }; rest(350) }
    fun press(label: String) { wait("button $label") { ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes(false).isNotEmpty() }; ui.onAllNodesWithContentDescription(label).onFirst().performMouseInput { click() }; rest(350) }
}

/** Lets the app's own work on the window's thread go on for a moment, although we stand on that thread ourselves. */
private fun pause(ms: Int) {
    val loop = Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop()
    Timer(ms) { loop.exit() }.apply { isRepeats = false; start() }
    loop.enter()
}

private fun onWindowThread(act: () -> Unit) {
    // The test library gives up after a minute otherwise, whatever it is told.
    System.setProperty("kotlinx.coroutines.test.default_timeout", "5m")
    var failed: Throwable? = null
    SwingUtilities.invokeAndWait { failed = runCatching(act).exceptionOrNull() }
    failed?.let { throw it }
}

/** Puts [desk] on a stage of the given size in dp, drawn [scale] times as fine. */
fun stage(desk: Desk, width: Int = 1180, height: Int = 760, scale: Float = 1f, act: Stage.() -> Unit) =
    onStage((width * scale).toInt(), (height * scale).toInt(), { s -> CompositionLocalProvider(LocalDensity provides Density(scale)) { Shell(desk, s.keys, s.grip, WindowMoves({}, {}, {}, false), s.goals, onOpenCall = {}, intro = false) } }, act)

/** The inside of one of the small windows, as [account] sees it. */
fun stageOf(account: Account, width: Int, height: Int, content: @Composable Stage.() -> Unit, act: Stage.() -> Unit) =
    onStage(width, height, { s -> Frame(account, s.remembered) { s.content() } }, act)

@OptIn(ExperimentalTestApi::class)
private fun onStage(width: Int, height: Int, content: @Composable (Stage) -> Unit, act: Stage.() -> Unit) = onWindowThread { runDesktopComposeUiTest(width, height) {
    mainClock.autoAdvance = false
    val s = Stage(this)
    // A window that is open and in front.
    val life = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
    runOnUiThread { life.lifecycle.currentState = Lifecycle.State.RESUMED }
    setContent { CompositionLocalProvider(LocalLifecycleOwner provides life, LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { s.opened += uri } }) { content(s) } }
    s.act()
} }
