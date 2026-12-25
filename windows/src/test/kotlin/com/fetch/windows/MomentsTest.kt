package com.fetch.windows

import com.fetch.core.data.Moments
import com.fetch.core.data.engine.FetchException
import com.fetch.core.database.StreakEntity
import com.fetch.core.protocol.Level
import com.fetch.core.protocol.Streaks
import com.fetch.core.protocol.StreakW
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the media server's clock says, and what [heard] it from: [hour] o'clock, [days] from a month ahead. There were no
 * photos of the day before 1.3.3, so days in the past wouldn't be believed.
 */
fun World.clock(hour: Int, vararg heard: Account, days: Long = 0) {
    val from = System.currentTimeMillis()
    val at = LocalDate.now().plusDays(30 + days).atTime(hour, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    relay.time = { at + System.currentTimeMillis() - from }
    heard.forEach { it.parts.engine.heard(at) }
}

suspend fun Account.moments(): Moments = parts.stories.moments.first()
suspend fun Account.runOf(who: String): StreakW? = parts.stories.run(who).first()
suspend fun Account.moment(title: String = "Today") = parts.stories.postMoment(storyPicture(), 540, 960, title, "")
/** As if there had been photos on [n] days in a row, the last one [ago] days ago. */
suspend fun Account.had(n: Int, ago: Long) = parts.stories.today().number.let { parts.database.stories().put(StreakEntity(me, it - ago - n + 1, "p".repeat(n), 0, 0)) }

/** Photos of the day and comments between accounts, without any screens. */
class MomentsTest {
    private companion object { const val OPEN = ",\"c\":true" }
    private suspend fun knowing(vararg all: Account) = until("they know what the others understand") { all.all { a -> a.parts.database.contacts().all().all { (it.speaks ?: 0) == Level.NOW } } }
    private suspend fun fails(what: String, act: suspend () -> Unit) = try { act(); throw AssertionError("$what worked") } catch (e: FetchException) { e.message!! }

    @Test fun `one photo a day, apart from the stories, with its run`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno); w.clock(15, ada, bruno)
            ada.had(4, 1)
            val first = ada.moment("Morning")
            until("Bruno has it") { bruno.moments().friends.singleOrNull()?.ring?.stories?.map { it.id } == listOf(first) }
            assertEquals(5, bruno.runOf(ada.me)!!.count)
            assertTrue("not among the stories", bruno.parts.stories.rings.first().isEmpty() && ada.parts.stories.mine.first().isEmpty())
            val second = ada.moment("Evening")
            until("replaced at both") { bruno.moments().friends.single().ring.stories.map { it.id } == listOf(second) && ada.moments().mine.ring.stories.map { it.id } == listOf(second) }
            assertEquals("still the same day", 5, ada.runOf(ada.me)!!.count)
            bruno.parts.stories.seen(second); bruno.parts.stories.seen(second)
            assertEquals("counted once", 1, bruno.runOf(bruno.me)!!.seen)
            until("Ada sees who looked") { ada.parts.stories.viewers(second).first().map { it.name } == listOf("Bruno") }
            ada.parts.stories.drop(second)
            until("the day doesn't count any more") { bruno.moments().friends.single().let { it.ring.stories.isEmpty() && it.run!!.count == 4 } }
            assertEquals(4, ada.runOf(ada.me)!!.count)
            ada.moment(); assertEquals("until there is another one", 5, ada.runOf(ada.me)!!.count)
        }
    }

    @Test fun `the wheel saves a day or ends the run, and friends hear of it`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno)
            w.clock(9, ada, bruno)
            ada.had(4, 2)
            val before = ada.runOf(ada.me)!!
            val red = Streaks.red(ada.me, before, before.last + 1)
            assertTrue(ada.parts.stories.spin(red))
            assertEquals(Streaks.Phase.OPEN, ada.parts.stories.today().let { Streaks.phase(ada.runOf(ada.me), it.number, it.hour) })
            until("Bruno knows") { bruno.runOf(ada.me)?.log == "pppp" + if (red) "r" else "b" }
            fails("a second try") { ada.parts.stories.spin(red) }
            ada.moment(); assertEquals(5, ada.runOf(ada.me)!!.count)

            bruno.had(3, 2)
            val his = bruno.runOf(bruno.me)!!
            assertFalse(bruno.parts.stories.spin(!Streaks.red(bruno.me, his, his.last + 1)))
            until("Ada knows") { ada.runOf(bruno.me)?.lost == true }
            fails("a try after a lost one") { bruno.parts.stories.spin(true) }
            bruno.moment(); assertEquals(1, bruno.runOf(bruno.me)!!.count); assertEquals("the longest stays", 3, bruno.runOf(bruno.me)!!.most)
        }
    }

    @Test fun `the wheel goes by the clock of the server, not by ours`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada")
            w.clock(9, ada); ada.had(4, 2)
            w.clock(13)
            fails("after noon") { ada.parts.stories.spin(true) }
            // Setting the clock of the device back is what a cheater would do. To the server it is a day later all the same.
            w.clock(9, days = 1)
            fails("a day late") { ada.parts.stories.spin(true) }
            assertEquals("pppp", ada.runOf(ada.me)!!.log)
            ada.moment(); assertEquals("a new run", 1, ada.runOf(ada.me)!!.count)
        }
    }

    @Test fun `it says once that a run is about to end`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada")
            fun at(hour: Int, days: Long = 0) = w.clock(hour, ada, days = days)
            at(9); ada.had(4, 1)
            Quiet.said.clear()
            at(15); ada.parts.stories.remind(); assertTrue("${Quiet.said}", Quiet.said.isEmpty())
            at(20); repeat(2) { ada.parts.stories.remind() }
            assertEquals(listOf("No photo today yet: Your streak of 4 days ends at midnight"), Quiet.said.toList())
            at(9, 1); repeat(2) { ada.parts.stories.remind() }
            assertEquals("You missed yesterday: Red or black: until noon the wheel can save your streak of 4 days", Quiet.said.last()); assertEquals(2, Quiet.said.size)
            at(13, 1); ada.parts.stories.remind(); assertEquals(2, Quiet.said.size)
        }
    }

    @Test fun `comments go through the author to everybody who sees the story`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno"); val clara = w.account("Clara"); val dan = w.account("Dan")
            befriend(ada, bruno); befriend(ada, clara); befriend(ada, dan); befriend(bruno, clara); knowing(ada, bruno, clara, dan)
            val id = ada.parts.stories.post(storyPicture(), 540, 960, "Alps", "", Streaks.DAY, listOf(dan.me))
            until("both have it") { bruno.shows(ada.me).size == 1 && clara.shows(ada.me).size == 1 }
            assertTrue(bruno.shows(ada.me).single().open)
            Quiet.said.clear()
            bruno.parts.stories.comment(id, "  Where is that?  ")
            until("Ada and Clara read it") { listOf(ada, clara).all { a -> a.parts.stories.notes(id).first().map { it.text } == listOf("Where is that?") } }
            assertTrue("${Quiet.said}", "Bruno commented: Open Fetch to see it" in Quiet.said)
            assertEquals("Clara knows Bruno", "Bruno", clara.parts.stories.notes(id).first().single().name)
            assertFalse("only its writer and Ada can take it down", clara.parts.stories.notes(id).first().single().droppable)
            ada.parts.stories.comment(id, "In Austria"); clara.parts.stories.comment(id, "Lovely")
            until("everybody has three") { listOf(ada, bruno, clara).all { it.parts.stories.notes(id).first().size == 3 } }
            assertEquals("Dan was left out", 0, dan.parts.database.stories().notes(id).size)
            val mine = bruno.parts.stories.notes(id).first().first { it.mine }
            bruno.parts.stories.dropComment(mine.id)
            until("his is gone") { listOf(ada, clara).all { a -> a.parts.stories.notes(id).first().none { it.id == mine.id } } }
            val hers = ada.parts.stories.notes(id).first().first { it.text == "Lovely" }
            ada.parts.stories.dropComment(hers.id)
            until("Ada took hers down") { listOf(bruno, clara).all { a -> a.parts.stories.notes(id).first().map { it.text } == listOf("In Austria") } }
            bruno.parts.stories.like(id, true)
            until("a heart") { ada.parts.stories.viewers(id).first().any { it.name == "Bruno" && it.liked } }
            bruno.parts.stories.like(id, false)
            until("taken back") { ada.parts.stories.viewers(id).first().none { it.liked } }
            ada.parts.stories.drop(id)
            until("they go with the story") { listOf(ada, bruno, clara).all { it.parts.database.stories().notes(id).isEmpty() } }
        }
    }

    @Test fun `a friend with an older version gets it all after the update`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno)
            // Greetings cross on the way, and a late one would tell her his real version again.
            delay(3_000)
            // Ada thinks Bruno has 1.3.2, which can't show any of this.
            ada.parts.database.contacts().setSpeaks(bruno.me, 0)
            val story = ada.parts.stories.post(storyPicture(), 540, 960, "Alps", "", Streaks.DAY, emptyList())
            val photo = ada.moment(); ada.parts.stories.comment(story, "Look")
            until("the story is there") { bruno.shows(ada.me).size == 1 }
            delay(2_500)
            assertTrue("nothing he couldn't read", bruno.moments().friends.single().let { it.ring.stories.isEmpty() && it.run == null } && bruno.parts.stories.notes(story).first().isEmpty())
            bruno.parts.database.link().setState("told", "0")
            w.close("Bruno")
            val updated = w.reopen("Bruno")
            until("the photo, the run and the comment") {
                updated.moments().friends.singleOrNull()?.let { it.ring.stories.map { s -> s.id } == listOf(photo) && it.run?.count == 1 } == true && updated.parts.stories.notes(story).first().map { it.text } == listOf("Look")
            }
            assertEquals("once is enough", Level.NOW.toString(), updated.parts.database.link().state("told"))
        }
    }

    @Test fun `stories from before the update take hearts and comments after it`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno)
            val id = ada.parts.stories.post(storyPicture(), 540, 960, "Alps", "", Streaks.DAY, emptyList())
            until("Bruno has it") { bruno.shows(ada.me).size == 1 }
            delay(2_000)
            // The way 1.3.2 made them.
            suspend fun Account.old() = parts.database.stories().get(id)!!.let { s -> assertTrue(s.body.contains(OPEN)); parts.database.stories().put(s.copy(body = s.body.replace(OPEN, ""))) }
            ada.old(); bruno.old()
            until("nothing but looking") { !bruno.shows(ada.me).single().open }
            w.close("Bruno"); val updated = w.reopen("Bruno")
            until("his update is enough when she has hers") { updated.shows(ada.me).single().open }
            updated.parts.stories.like(id, true); updated.parts.stories.comment(id, "Finally")
            until("both arrive") { ada.parts.stories.viewers(id).first().any { it.liked } && ada.parts.stories.notes(id).first().any { it.text == "Finally" } }
            updated.old(); w.close("Ada"); val hers = w.reopen("Ada")
            until("her update opens it for everybody") { updated.shows(ada.me).single().open && hers.parts.stories.mine.first().single().open }
        }
    }

    @Test fun `a linked computer does all of it too`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno); w.clock(15, ada, bruno)
            ada.had(4, 1)
            val pc = w.link(ada); w.clock(15, pc)
            until("the run came along") { pc.runOf(ada.me)?.count == 4 }
            val photo = pc.moment()
            until("shown everywhere", 40) { listOf(ada, pc).all { it.moments().mine.ring.stories.map { s -> s.id } == listOf(photo) && it.runOf(ada.me)?.count == 5 } && bruno.runOf(ada.me)?.count == 5 }
            bruno.parts.stories.comment(photo, "Nice one")
            until("read on the computer") { pc.parts.stories.notes(photo).first().map { it.text } == listOf("Nice one") }
            pc.parts.stories.comment(photo, "Thanks")
            until("answered from there") { bruno.parts.stories.notes(photo).first().map { it.text } == listOf("Nice one", "Thanks") }
            val his = bruno.moment()
            until("his is on the computer") { pc.moments().friends.any { it.ring.stories.isNotEmpty() } }
            pc.parts.stories.like(his, true); pc.parts.stories.seen(his)
            until("a heart from there") { bruno.parts.stories.viewers(his).first().any { it.liked } }
            until("seen is counted once, on both") { pc.runOf(ada.me)?.seen == 1 && ada.runOf(ada.me)?.seen == 1 }
            w.clock(9, ada, pc); ada.had(4, 2)
            val s = ada.runOf(ada.me)!!; val red = Streaks.red(ada.me, s, s.last + 1)
            assertTrue("a bet from the computer", pc.parts.stories.spin(red))
            assertEquals(5, ada.runOf(ada.me)!!.log.length)
        }
    }
}
