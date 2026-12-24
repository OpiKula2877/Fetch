package com.fetch.app

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.foundation.layout.Column
import com.fetch.core.model.CallSide
import com.fetch.core.model.Unfold
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.MenuItem
import com.fetch.core.designsystem.BurstMenu
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.spills
import com.fetch.core.designsystem.SpillHost
import com.fetch.core.designsystem.Pattern
import com.fetch.core.designsystem.BannerScene
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsProperties
import com.fetch.core.designsystem.Preset
import com.fetch.core.designsystem.ChatBackground
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import com.fetch.core.model.ProfileLook
import com.fetch.core.model.ProfileEffect
import com.fetch.core.model.PictureFrame
import com.fetch.core.designsystem.ProfileHeader
import com.fetch.core.designsystem.ColourField
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.click
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fetch.core.designsystem.FetchTheme
import com.fetch.core.designsystem.PinPad
import com.fetch.core.model.IntroLength
import com.fetch.feature.home.AvatarButton
import com.fetch.feature.home.MenuTarget
import com.fetch.feature.home.ProfileMenu
import com.fetch.feature.home.RelaySummary
import com.fetch.feature.intro.IntroScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun introSkipsOnTap() {
        var finished = false
        rule.setContent { FetchTheme { IntroScreen(IntroLength.FULL, sound = false, vibration = false, onFinished = { finished = true }) } }
        rule.onNodeWithTag("intro").assertIsDisplayed().performClick()
        rule.waitUntil(2_000) { finished }
        assertTrue(finished)
    }

    @Test fun introFinishesOnItsOwn() {
        var finished = false
        rule.setContent { FetchTheme { IntroScreen(IntroLength.SHORT, sound = false, vibration = false, onFinished = { finished = true }) } }
        rule.waitUntil(5_000) { finished }
        assertTrue(finished)
    }

    @Test fun avatarWobblesThenOpensMenu() {
        var opened by mutableStateOf(false)
        var picked: MenuTarget? = null
        rule.setContent {
            FetchTheme {
                AvatarButton(me = null, onOpen = { opened = true })
                if (opened) {
                    ProfileMenu(
                        me = null, relays = RelaySummary(5, 6), hasPin = false,
                        onStatus = {}, onPick = { picked = it }, onLock = {}, onDismiss = { opened = false },
                    )
                }
            }
        }
        rule.onNodeWithTag("avatar").performClick()
        rule.waitUntil(2_000) { opened }
        rule.onNodeWithTag("profile_menu").assertIsDisplayed()
        rule.onNodeWithText("Share code & password").assertIsDisplayed()
        rule.onNodeWithText("Settings").performClick()
        rule.waitForIdle()
        assertEquals(MenuTarget.SETTINGS, picked)
    }

    @Test fun pinPadTypesDigits() {
        val typed = StringBuilder()
        rule.setContent { FetchTheme { PinPad(onDigit = { typed.append(it) }, onDelete = { typed.setLength(typed.length - 1) }) } }
        rule.onNodeWithText("1").performClick()
        rule.onNodeWithText("9").performClick()
        rule.onNodeWithText("0").performClick()
        assertEquals("190", typed.toString())
    }

    private fun hsv(v: Long) = FloatArray(3).also { android.graphics.Color.colorToHSV(v.toInt(), it) }

    @Test fun anyColourIsOneTouchAway() {
        var color by mutableStateOf(0L)
        rule.setContent { FetchTheme { ColourField("Accent", color, { color = it }, none = true) } }
        rule.onNodeWithContentDescription("Accent: hue").performTouchInput { click(topLeft) }
        rule.waitForIdle()
        assertEquals("far left is red", 0f, hsv(color)[0], 2f)
        assertEquals("the top is strongest", 1f, hsv(color)[1], 0.02f)
        rule.onNodeWithContentDescription("Accent: hue").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(width / 4f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(0f, height / 4f)); up() }
        rule.waitForIdle()
        assertEquals("the knob follows the finger sideways", 270f, hsv(color)[0], 6f)
        assertEquals("and down", 0.25f, hsv(color)[1], 0.08f)
        rule.onNodeWithContentDescription("No colour").performClick()
        assertEquals(0L, color)
    }

    /** A drag is saved once, at its end. Until then only the preview hears of it, and no late answer moves the knob back. */
    @Test fun aDragIsSavedOnce() {
        val saved = mutableListOf<Long>(); var seen = 0
        var value by mutableStateOf(0xFFFF0000L)
        rule.setContent { FetchTheme { ColourField("Accent", value, { saved += it }, onDrag = { seen++ }) } }
        val field = rule.onNodeWithContentDescription("Accent: hue")
        field.performTouchInput { down(center); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(width / 50f, 0f)) } }
        rule.waitForIdle()
        assertEquals("nothing is saved under the finger", 0, saved.size)
        assertTrue("the preview follows", seen > 0)
        value = 0xFF00FF00L
        rule.waitForIdle()
        assertEquals("a late answer leaves the knob alone", 252f, field.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current * 360f, 8f)
        field.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, saved.size)
        assertEquals(252f, hsv(saved.single())[0], 8f)
    }

    /** A page that is scrolled by a finger on the field must not change the colour. */
    @Test fun scrollingOverTheFieldLeavesTheColourAlone() {
        var changes = 0
        rule.setContent { FetchTheme { ColourField("Accent", 0xFF8AB4FFL, { changes++ }) } }
        rule.onNodeWithContentDescription("Accent: hue").performTouchInput { swipe(center, bottomCenter, 60) }
        rule.waitForIdle()
        assertEquals(0, changes)
    }

    @Test fun aColourCanBeTyped() {
        var color by mutableStateOf(0xFFEDEDEDL)
        rule.setContent { FetchTheme { ColourField("Accent", color, { color = it }) } }
        rule.onNodeWithContentDescription("Accent: code").performTextReplacement("#8cc8ff")
        rule.waitForIdle()
        assertEquals(0xFF8CC8FFL, color)
        val shown = rule.onNodeWithContentDescription("Accent: hue").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(hsv(color)[0], shown * 360f, 2f)
    }

    /** Every frame and effect draws, still and moving, with and without colours. */
    @Test fun everyProfileLookDraws() {
        var look by mutableStateOf(ProfileLook())
        rule.mainClock.autoAdvance = false
        rule.setContent { FetchTheme { ProfileHeader("ada", "Ada", null, look = look, about = "hello") } }
        PictureFrame.entries.forEach { f -> look = look.copy(frame = f, accent = 0xFF112233, accent2 = 0xFFFF0000); rule.mainClock.advanceTimeBy(600); rule.onNodeWithText("Ada").assertIsDisplayed() }
        ProfileEffect.entries.forEach { e -> look = look.copy(effect = e); rule.mainClock.advanceTimeBy(600); rule.onNodeWithText("hello").assertIsDisplayed() }
    }

    /** What reaches out of a banner covers neither the title nor the name, takes no taps, and a banner from the future is no trouble. */
    @Test fun everyBannerDraws() {
        var look by mutableStateOf(ProfileLook())
        var back = 0; var photo = 0
        rule.mainClock.autoAdvance = false
        rule.setContent { FetchTheme { SpillHost { Column { FetchTopBar("Profile", onBack = { back++ }); Column(Modifier.spills()) { ProfileHeader("ada", "Ada", null, look = look, about = "hello", onPicture = { photo++ }) } } } } }
        val all = BannerScene.entries.map { it.key } + Pattern.entries.map { it.key } + "something from 2030"
        listOf(0L, 0xFF5CE1E6L).forEach { a -> all.forEach { b ->
            look = ProfileLook(accent = a, banner = b); rule.mainClock.advanceTimeBy(400)
            rule.onNodeWithText("Ada").assertIsDisplayed(); rule.onNodeWithText("Profile").assertIsDisplayed()
            rule.onNodeWithContentDescription("Back").performClick(); rule.onNode(SemanticsMatcher("picture") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Change the picture" }).performClick()
        } }
        assertEquals(all.size * 2, back); assertEquals(all.size * 2, photo)
    }

    /** On a phone the call shows one button first. Each way of unfolding ends with every control in reach. */
    @Test fun theCallButtonUnfoldsInEveryWay() {
        var style by mutableStateOf(Unfold.GLITCH); var side by mutableStateOf(CallSide.MIDDLE); var open by mutableStateOf(false)
        val names = listOf("Mute", "Camera", "Share", "Speaker", "Sounds", "End"); val pressed = mutableListOf<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent { FetchTheme { BurstMenu(names.map { n -> MenuItem(FetchIcons.Mic, n, ends = n == "End") { pressed += n } }, open, { open = it }, side, style, muted = true) } }
        Unfold.entries.forEach { u -> CallSide.entries.forEach { p ->
            style = u; side = p; pressed.clear(); rule.mainClock.advanceTimeBy(200)
            rule.onNodeWithContentDescription("End").assertDoesNotExist()
            rule.onNodeWithContentDescription("Call controls").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Microphone off, Folded")).performClick()
            rule.mainClock.advanceTimeBy(900)
            names.forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed().performClick(); rule.mainClock.advanceTimeBy(60) }
            assertEquals("$u $p", names, pressed.toList())
            rule.onNodeWithContentDescription("Call controls").performClick(); rule.mainClock.advanceTimeBy(700)
        } }
    }

    /** Unless somebody wants the one button, all of them stand in a row. It has to fit the narrowest phone. */
    @Test fun theCallButtonsStandInARow() {
        var side by mutableStateOf(CallSide.MIDDLE)
        val names = listOf("Mute", "Camera", "Share", "Speaker", "Sounds", "End"); val pressed = mutableListOf<String>()
        rule.setContent { FetchTheme { Box(Modifier.width(320.dp).padding(horizontal = 12.dp).testTag("row")) { BurstMenu(names.map { n -> MenuItem(FetchIcons.Mic, n, ends = n == "End") { pressed += n } }, false, { }, side, Unfold.GLITCH, muted = true, folds = false) } } }
        CallSide.entries.forEach { p ->
            side = p; pressed.clear(); rule.waitForIdle()
            rule.onNodeWithContentDescription("Call controls").assertDoesNotExist()
            val row = rule.onNodeWithTag("row").getUnclippedBoundsInRoot()
            val places = names.map { rule.onNodeWithContentDescription(it).getUnclippedBoundsInRoot() }
            assertTrue("$p: $places", places.all { it.left >= row.left - 1.dp && it.right <= row.right + 1.dp } && places.zipWithNext().all { (a, b) -> a.right <= b.left })
            names.forEach { rule.onNodeWithContentDescription(it).performClick() }
            assertEquals("$p", names, pressed.toList())
        }
    }

    @Test fun everyBackgroundDraws() {
        var preset by mutableStateOf(Preset.NONE)
        var tint by mutableStateOf<Color?>(null)
        rule.setContent { FetchTheme { ChatBackground("preset:${preset.key}", Modifier.testTag("background"), tint = tint) } }
        listOf(null, Color.Red).forEach { t -> Preset.entries.forEach { p -> tint = t; preset = p; rule.waitForIdle(); rule.onNodeWithTag("background").captureToImage() } }
    }
}
