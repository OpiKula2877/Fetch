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

    @Test fun `nonsense is not a look`() {
        assertNull(LookCode.read("fetch-look:zzzzzz-0-00000-none"))
        assertNull(LookCode.read("fetch-look:8cc8ff-0-99999-none"))
        assertNull(LookCode.read("hello"))
    }
}
