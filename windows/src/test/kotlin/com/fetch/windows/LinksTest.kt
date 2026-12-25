package com.fetch.windows

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.text.TextLayoutResult
import com.fetch.core.common.PageHead
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.nostr.PagePeek
import com.fetch.core.protocol.Fx
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO

/** Links in messages: they open with one click, and carry what their page says about itself. */
@OptIn(ExperimentalTestApi::class)
class LinksTest {
    private val url = "https://trams.example/night?line=9"

    private inner class Two(w: World) {
        val desk = w.desk("Ada")
        val ada = desk.current.value!!
        val bruno = w.account("Bruno")
        val a: String
        val b: String
        val asked = CopyOnWriteArrayList<String>()
        init {
            val c = runBlocking { befriend(ada, bruno) }; a = c.first; b = c.second
            site { PagePeek.Page(PageHead("Night trams", "Where they go when everybody sleeps", "Trams", null), picture(1200, 630)) }
        }
        fun site(page: () -> PagePeek.Page?) { ada.parts.cards.peek = { asked += it; page() } }
        fun got(): List<Message> = runBlocking { bruno.parts.chats.timeline(b).first().filter { it.kind != MessageKind.SYSTEM } }
    }

    private fun chat(act: Stage.(Two) -> Unit) = World().use { w -> val t = Two(w); stage(t.desk, 1180, 860) { click("Bruno"); rest(300); act(t) } }

    private fun picture(w: Int, h: Int): ByteArray {
        val i = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        i.createGraphics().apply { paint = GradientPaint(0f, 0f, Color(20, 30, 60), w.toFloat(), h.toFloat(), Color(240, 150, 90)); fillRect(0, 0, w, h); color = Color.WHITE; fillOval(w / 3, h / 4, h / 2, h / 2); dispose() }
        return ByteArrayOutputStream().also { ImageIO.write(i, "jpg", it) }.toByteArray()
    }

    /** The middle of [part] inside the last text that contains it. */
    private fun Stage.spot(part: String): Offset {
        val l = mutableListOf<TextLayoutResult>()
        ui.onAllNodesWithText(part, substring = true).onLast().fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(l)
        return l[0].getBoundingBox(l[0].layoutInput.text.indexOf(part) + part.length / 2).center
    }

    @Test fun `a click on an address opens it, and only that`() = chat { t ->
        t.site { null }
        say("see $url or ||https://secret.example/x|| tomorrow")
        waitText(url, part = true); rest(400)
        val line = { ui.onAllNodesWithText("tomorrow", substring = true).onLast() }
        val link = spot(url); val word = spot("tomorrow"); val hidden = spot("https://secret.example/x")
        line().performMouseInput { click(word) }; rest(300)
        assertEquals(emptyList<String>(), opened)
        line().performMouseInput { click(link) }; rest(300)
        assertEquals(listOf(url), opened)
        line().performMouseInput { click(hidden) }; rest(300)
        assertEquals("the first click only uncovers it", listOf(url), opened)
        line().performMouseInput { click(hidden) }; rest(300)
        assertEquals(listOf(url, "https://secret.example/x"), opened)
        // The message's own menu still opens, with the right button as well as with a long touch.
        line().performMouseInput { rightClick(link) }; rest(400)
        waitText("Copy text"); escape()
        wait("the menu to close") { !sees("Copy text") }
        line().performTouchInput { longClick(link) }; rest(400)
        waitText("Copy text"); escape()
        assertEquals(2, opened.size)
    }

    @Test fun `a link takes its preview along`() = chat { t ->
        write("go $url")
        waitText("Night trams"); shot("link-writing")
        assertEquals(listOf(url), t.asked)
        say("")
        wait("Bruno's preview") { t.got().any { it.effect is Fx.Link } }
        val sent = t.got().first { it.effect is Fx.Link }
        val fx = sent.effect as Fx.Link
        assertEquals("go $url", sent.body)
        assertEquals("$url Night trams Where they go when everybody sleeps", "${fx.url} ${fx.title} ${fx.about}")
        assertTrue("a picture of ${fx.picture?.size} bytes", fx.picture!!.size in 1_000..13_000)
        waitText("trams.example"); rest(500); shot("link-card")
        click("Night trams")
        assertEquals(listOf(url), opened)
        ui.onAllNodesWithText("Night trams").onLast().performMouseInput { rightClick() }; rest(400)
        waitText("Copy text")
        // Other words, the same address: the card stays. No address: no card.
        click("Edit"); clear("go $url"); say("run $url")
        waitText("run $url"); assertTrue(sees("Night trams"))
        menu("run $url"); click("Edit"); clear("run $url"); say("stay home")
        waitText("stay home"); wait("the card to go") { !sees("Night trams") }
        wait("Bruno's edit") { t.got().any { it.body == "stay home" } }
        assertEquals(1, t.asked.size)
    }

    private fun Stage.clear(was: String) { wait("the text to edit") { ui.onAllNodesWithTag("composer_input").fetchSemanticsNodes(false).isNotEmpty() && sees(was) }; type(List(was.length) { androidx.compose.ui.input.key.Key.Backspace }) }

    @Test fun `the preview can be left out`() = chat { t ->
        write(url)
        waitText("Night trams"); press("Leave the preview out")
        wait("the preview to go") { !sees("Night trams") }
        say("")
        wait("Bruno's message") { t.got().any { it.body == url } }
        assertNull(t.got().first { it.body == url }.effect)
        // The next message may have one again.
        write(url); waitText("Night trams"); say("")
        wait("Bruno's preview") { t.got().any { it.effect is Fx.Link } }
    }

    @Test fun `a slow site doesn't mix up messages, a dead one doesn't hold them`() = chat { t ->
        t.site { Thread.sleep(2_000); PagePeek.Page(PageHead("Slow", null, null, null), null) }
        say("first $url")
        waitText("Getting the link preview")
        say("second")
        wait("both") { t.got().size == 2 }
        assertEquals(listOf("first $url", "second"), t.got().sortedBy { it.createdAt }.map { it.body })
        assertEquals("Slow", (t.got().first { it.body.startsWith("first") }.effect as Fx.Link).title)
        t.site { Thread.sleep(20_000); null }
        val began = System.currentTimeMillis()
        say("https://dead.example/x")
        wait("the one without a preview") { t.got().any { it.body == "https://dead.example/x" && it.effect == null } }
        assertTrue("${System.currentTimeMillis() - began} ms", System.currentTimeMillis() - began < 6_000)
    }

    @Test fun `nobody is asked when previews are off`() = chat { t ->
        runBlocking { t.ada.parts.settings.update { it.copy(linkPreviews = false) } }
        write(url); rest(900); say("")
        wait("Bruno's message") { t.got().any { it.body == url } }
        assertNull(t.got().single().effect)
        assertEquals(emptyList<String>(), t.asked)
        assertFalse(sees("Night trams"))
    }

    @Test fun `a card can't lead elsewhere than the words`() = chat { t ->
        runBlocking { t.bruno.parts.engine.sendText(t.b, "look https://good.example", fx = Fx.Link("https://evil.example", "Good site")) }
        waitText("look https://good.example"); rest(600)
        assertFalse(sees("Good site"))
    }
}
