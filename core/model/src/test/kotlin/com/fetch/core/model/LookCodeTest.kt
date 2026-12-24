package com.fetch.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LookCodeTest {
    private val s = AppSettings(accent = 0xFF8CC8FF, accent2 = 0xFFB28DFF, tone = Tone.MIDNIGHT, bubbleStyle = BubbleStyle.SHARP, grain = false, crtEffect = true, globalChatBackground = "preset:stars")

    @Test fun `a look survives being written and read`() {
        val back = LookCode.read("try this: ${LookCode.of(s).write()} it's nice")!!
        assertEquals(LookCode.of(s), back)
        val worn = back.on(AppSettings())
        assertEquals(LookCode.of(s), LookCode.of(worn)); assertEquals("preset:stars", worn.globalChatBackground)
    }

    @Test fun `photos never leave the phone`() = assertEquals(null, LookCode.of(s.copy(globalChatBackground = "/data/me.jpg")).background)

    @Test fun `what moves behind the app comes along`() {
        val code = LookCode.of(s.copy(scene = "leaf")).write()
        assertEquals("leaf", LookCode.read(code)!!.on(AppSettings()).scene)
        // Exactly what 1.1 looks for: it finds its own part and never sees the rest.
        val old = Regex("""fetch-look:([0-9a-f]{6})-(0|[0-9a-f]{6})-([0-9]{5})-([a-z]{2,12})""", RegexOption.IGNORE_CASE)
        assertEquals("stars", old.find(code)!!.groupValues[4])
    }

    @Test fun `a code from an older version leaves our scene alone`() {
        val worn = LookCode.read("fetch-look:8cc8ff-0-00010-stars")!!.on(AppSettings(scene = "moire"))
        assertEquals("moire", worn.scene); assertEquals("preset:stars", worn.globalChatBackground)
    }

    @Test fun `nonsense is not a look`() {
        assertNull(LookCode.read("fetch-look:zzzzzz-0-00000-none"))
        assertNull(LookCode.read("fetch-look:8cc8ff-0-99999-none"))
        assertNull(LookCode.read("hello"))
    }
}
