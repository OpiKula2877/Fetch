package com.fetch.app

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

    @Test fun ownColourIsMixedWithTheSliders() {
        var color by mutableStateOf(0L)
        rule.setContent { FetchTheme { ColourField(color, listOf(0xFFEDEDEDL), { color = it }, none = true) } }
        rule.onNodeWithContentDescription("Colour 1").performClick()
        assertEquals(0xFFEDEDEDL, color)
        rule.onNodeWithContentDescription("Your own colour").performClick()
        rule.onNodeWithContentDescription("Hue").performTouchInput { click(centerLeft) }
        rule.waitForIdle()
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(color.toInt(), it) }
        assertEquals("far left is red", 0f, hsv[0], 2f)
        rule.onNodeWithContentDescription("No colour").performClick()
        assertEquals(0L, color)
    }

    /** Settings save in the background, so the colour comes back a moment after the tap. */
    @Test fun slidersStartOnTheColourTheyMix() {
        var color by mutableStateOf(0xFFEDEDEDL)
        var saved = color
        rule.setContent { FetchTheme { ColourField(color, listOf(0xFFEDEDEDL), { saved = it }) } }
        rule.onNodeWithContentDescription("Your own colour").performClick()
        rule.waitForIdle()
        color = saved
        rule.waitForIdle()
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(color.toInt(), it) }
        val shown = rule.onNodeWithContentDescription("Hue").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(hsv[0], shown * 360f, 2f)
    }

    /** Every frame and effect draws, still and moving, with and without colours. */
    @Test fun everyProfileLookDraws() {
        var look by mutableStateOf(ProfileLook())
        rule.mainClock.autoAdvance = false
        rule.setContent { FetchTheme { ProfileHeader("ada", "Ada", null, look = look, about = "hello") } }
        PictureFrame.entries.forEach { f -> look = look.copy(frame = f, accent = 0xFF112233, accent2 = 0xFFFF0000); rule.mainClock.advanceTimeBy(600); rule.onNodeWithText("Ada").assertIsDisplayed() }
        ProfileEffect.entries.forEach { e -> look = look.copy(effect = e); rule.mainClock.advanceTimeBy(600); rule.onNodeWithText("hello").assertIsDisplayed() }
    }

    @Test fun everyBackgroundDraws() {
        var preset by mutableStateOf(Preset.NONE)
        var tint by mutableStateOf<Color?>(null)
        rule.setContent { FetchTheme { ChatBackground("preset:${preset.key}", Modifier.testTag("background"), tint = tint) } }
        listOf(null, Color.Red).forEach { t -> Preset.entries.forEach { p -> tint = t; preset = p; rule.waitForIdle(); rule.onNodeWithTag("background").captureToImage() } }
    }
}
