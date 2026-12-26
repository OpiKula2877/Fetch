package com.fetch.windows

import com.fetch.core.data.Moments
import com.fetch.core.data.engine.FetchException
import com.fetch.core.database.StreakEntity
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.Level
import com.fetch.core.protocol.MomentW
import com.fetch.core.protocol.Streaks
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.TagW
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * What the media server's clock says, and what [heard] it from: [hour] o'clock, [days] from a month ahead. There were no
 * photos of the day before 1.3.3, so days in the past wouldn't be believed.
 */
fun World.clock(hour: Int, vararg heard: Account, days: Long = 0, minute: Int = 5) {
    val from = System.currentTimeMillis()
    val at = LocalDate.now(Streaks.ZONE).plusDays(30 + days).atTime(hour, minute).atZone(Streaks.ZONE).toInstant().toEpochMilli()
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

    @Test fun `a photo is gone at midnight, however late it was taken`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno); w.clock(20, ada, bruno); ada.had(4, 1)
            val first = ada.moment("Evening")
            suspend fun Account.seesOf(id: String) = moments().let { m -> (m.friends.map { it.ring } + m.mine.ring).first { it.authorId == id }.stories.map { it.id } }
            until("Bruno has it") { bruno.seesOf(ada.me) == listOf(first) }
            w.clock(23, ada, bruno, minute = 59); assertEquals(listOf(first), ada.seesOf(ada.me))
            // Four hours after it was taken, and still in the table of both.
            w.clock(0, ada, bruno, days = 1, minute = 0)
            assertTrue(ada.seesOf(ada.me).isEmpty() && bruno.seesOf(ada.me).isEmpty())
            assertEquals("the run goes on", Streaks.Phase.OPEN, ada.parts.stories.today().let { Streaks.phase(ada.runOf(ada.me), it.number, it.hour) })
            val second = ada.moment("Just after midnight")
            until("the next one") { bruno.seesOf(ada.me) == listOf(second) && ada.seesOf(ada.me) == listOf(second) }
            assertEquals(6, ada.runOf(ada.me)!!.count)

            // Whoever is looking sees it go.
            val end = LocalDateTime.of(LocalDate.now(Streaks.ZONE).plusDays(32), java.time.LocalTime.MIDNIGHT).atZone(Streaks.ZONE).toInstant().toEpochMilli()
            ada.parts.engine.heard(end - 3_000); assertEquals(listOf(second), ada.seesOf(ada.me))
            kotlinx.coroutines.withTimeout(10_000) { ada.parts.stories.moments.first { it.mine.ring.stories.isEmpty() } }
            assertTrue(ada.parts.engine.time() >= end)
        }
    }

    @Test fun `ours stays in the archive when its day is over, on the computer too, and nobody else keeps it`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno)
            val pc = w.link(ada)
            w.clock(20, ada, bruno, pc); ada.had(4, 1)
            suspend fun Account.archive() = parts.stories.archive.first().map { it.id }
            /** As if the time had come: rows go by the clock of the device, which nobody sets here. */
            suspend fun Account.sweep(id: String) { parts.database.stories().let { s -> s.put(s.get(id)!!.copy(until = System.currentTimeMillis() - 1)) }; until("swept away") { parts.database.stories().get(id) == null } }
            val replaced = ada.moment("Noon"); val first = ada.moment("Evening")
            assertEquals("only the one that stayed", listOf(first), ada.archive())
            until("Bruno has it") { bruno.moments().friends.single().ring.stories.map { it.id } == listOf(first) }
            until("the computer knows") { pc.archive() == listOf(first) }

            w.clock(8, ada, bruno, pc, days = 1)
            assertTrue("gone from today", ada.moments().mine.ring.stories.isEmpty() && bruno.moments().friends.single().ring.stories.isEmpty())
            ada.sweep(first); bruno.sweep(first); delay(800)
            assertEquals(listOf(first), ada.archive()); assertTrue("the picture itself", ada.parts.stories.picture(first)!!.length() > 100)
            assertEquals(null, ada.parts.stories.picture(replaced))
            assertTrue("nothing at Bruno's", bruno.archive().isEmpty() && bruno.parts.stories.picture(first) == null)
            assertTrue("the computer shows it", pc.parts.stories.picture(first) != null)

            val second = ada.moment("Next day"); assertEquals(listOf(first, second), ada.archive())
            until("the computer has both") { pc.archive() == listOf(first, second) }
            pc.parts.stories.dropKept(first)
            until("deleted from the computer") { ada.archive() == listOf(second) && pc.archive() == listOf(second) }
            assertEquals("the streak stays", 6, ada.runOf(ada.me)!!.count)
            until("its file too") { ada.parts.stories.picture(first) == null }
            ada.parts.stories.dropKept(second)
            until("today's goes everywhere") { ada.archive().isEmpty() && ada.moments().mine.ring.stories.isEmpty() && bruno.moments().friends.single().ring.stories.isEmpty() }
            assertEquals(5, ada.runOf(ada.me)!!.count)
        }
    }

    @Test fun `a photo from before there was an archive is taken over`() = World().use { w ->
        runBlocking {
            var ada = w.account("Ada")
            val pc = w.link(ada); pc.parts.guest.active(true)
            w.clock(8, ada, pc)
            suspend fun Account.archive() = parts.stories.archive.first().map { it.id }
            val id = ada.moment()
            ada.parts.database.stories().dropKept(id)
            until("as with an older version") { ada.archive().isEmpty() && pc.archive().isEmpty() }
            w.close("Ada"); ada = w.reopen("Ada")
            until("taken over") { ada.archive() == listOf(id) }
            assertTrue(ada.parts.stories.picture(id) != null)
            until("the computer finds its phone", 60) { pc.parts.guest.state.value.there }
            until("and hears of it", 40) { pc.archive() == listOf(id) }
        }
    }

    @Test fun `comments and hearts stay with a photo in the archive`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno)
            val pc = w.link(ada)
            w.clock(20, ada, bruno, pc)
            val id = ada.moment()
            until("Bruno has it") { bruno.moments().friends.single().ring.stories.map { it.id } == listOf(id) }
            bruno.parts.stories.seen(id); bruno.parts.stories.like(id, true); bruno.parts.stories.comment(id, "Lovely")
            suspend fun Account.has() = parts.stories.notes(id).first().map { it.text } == listOf("Lovely") && parts.stories.viewers(id).first().singleOrNull()?.liked == true
            until("Ada and her computer have both") { ada.has() && pc.has() }
            w.clock(8, ada, bruno, pc, days = 1)
            listOf(ada, bruno).forEach { a -> a.parts.database.stories().let { s -> s.put(s.get(id)!!.copy(until = System.currentTimeMillis() - 1)) }; until("swept away") { a.parts.database.stories().get(id) == null } }
            delay(800)
            assertTrue("still there", ada.has() && pc.has())
            assertTrue("not at Bruno's", bruno.parts.stories.notes(id).first().isEmpty())
            ada.parts.stories.dropKept(id)
            until("gone with the photo") { listOf(ada, pc).all { it.parts.stories.notes(id).first().isEmpty() && it.parts.stories.viewers(id).first().isEmpty() } }
        }
    }

    @Test fun `a photo filed under the day before moves to its own`() = World().use { w ->
        runBlocking {
            var ada = w.account("Ada")
            val id = ada.moment()
            val dao = ada.parts.database.stories()
            val kept = dao.kept(id)!!
            val day = Streaks.day(kept.at)
            assertEquals("filed right to begin with", day, kept.day)
            // As a wrong clock would have left it.
            dao.refile(id, day - 1, kept.body.replace("\"d\":$day", "\"d\":${day - 1}"))
            dao.put(StreakEntity(ada.me, day - 1, "p", 0, 0))
            assertEquals(day - 1, ada.parts.stories.archive.first().single().day)
            w.close("Ada"); ada = w.reopen("Ada")
            until("on its own day") { ada.parts.stories.archive.first().single().day == day }
            assertEquals(StreakW(day - 1, "pp"), ada.runOf(ada.me))
        }
    }

    @Test fun `it ends at midnight by itself, and counts for friends who were offline`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno); knowing(ada, bruno)
            w.close("Bruno")
            // Over before he is back.
            ada.had(2, 1)
            ada.parts.engine.postStory(Body.Story("ab".repeat(16), System.currentTimeMillis(), System.currentTimeMillis() + 2_000, picture = Body.Media(mime = "image/jpeg", size = 9, inline = ByteArray(9)), moment = MomentW(0, StreakW())))
            delay(3_000)
            val back = w.reopen("Bruno")
            until("the days without the photo") { back.runOf(ada.me)?.count == 3 }
            assertTrue(back.moments().friends.single().ring.stories.isEmpty())

            val s = ada.moment().let { id -> ada.moments().mine.ring.stories.single { it.id == id } }
            assertEquals("not 24 hours", maxOf(Streaks.end(s.day!!), s.at + 60_000).toDouble(), s.until.toDouble(), 5_000.0)
            until("the same for Bruno") { back.moments().friends.single().ring.stories.singleOrNull()?.until == s.until }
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

    @Test fun `whoever is named in a comment hears of it, and nobody learns more than a name`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno"); val clara = w.account("Clara"); val dan = w.account("Dan")
            befriend(ada, bruno); befriend(ada, clara); befriend(ada, dan); befriend(bruno, dan); knowing(ada, bruno, clara, dan)
            bruno.parts.chats.setNickname(ada.me, "The boss")
            val id = ada.parts.stories.post(storyPicture(), 540, 960, "Alps", "", Streaks.DAY, listOf(dan.me))
            until("both have it") { bruno.shows(ada.me).size == 1 && clara.shows(ada.me).size == 1 }
            suspend fun Account.can() = parts.stories.taggable(id).map { it.name to it.shown }
            suspend fun Account.note(text: String) = parts.stories.notes(id).first().firstOrNull { it.text == text }
            /** Names [who] at the beginning of a comment, as the screen does it. */
            suspend fun Account.names(who: String, rest: String): String {
                val p = parts.stories.taggable(id).first { it.name == who }
                return "@$who $rest".also { parts.stories.comment(id, it, listOf(TagW(p.tag, 0, who.length + 1))) }
            }
            assertEquals("Dan doesn't see it", setOf("Bruno", "Clara"), ada.can().map { it.first }.toSet())
            assertEquals("the author first, under their own name", "Ada" to "The boss", bruno.can().first())
            assertFalse("Clara is a stranger to Bruno", bruno.can().any { it.first == "Clara" })
            clara.parts.stories.comment(id, "Lovely"); until("Bruno reads it") { bruno.note("Lovely") != null }
            assertTrue("now she can be named", bruno.can().any { it.first == "Clara" })

            Quiet.said.clear()
            val one = bruno.names("Clara", "were you there?")
            until("Clara hears of it") { Quiet.said.any { it.startsWith("Bruno mentioned you") } }
            assertEquals("Ada only of a comment", 1, Quiet.said.count { it.startsWith("Bruno commented") }); assertEquals(2, Quiet.said.size)
            until("there") { clara.note(one)?.names?.singleOrNull()?.me == true }
            listOf(ada, bruno).forEach { a -> assertEquals(listOf(Triple(0, 6, false)), a.note(one)!!.names.map { Triple(it.from, it.to, it.me) }) }

            Quiet.said.clear()
            val two = bruno.names("Ada", "is right"); until("Ada") { ada.note(two)?.names?.single()?.me == true }
            until("said once, as a mention") { Quiet.said.toList() == listOf("Bruno mentioned you: Open Fetch to see it") }
            assertTrue("the nickname stays with Bruno", ada.parts.stories.notes(id).first().none { "boss" in it.text })
            Quiet.said.clear(); val three = ada.names("Bruno", "thanks"); until("Bruno") { bruno.note(three)?.names?.single()?.me == true }
            until("by what he calls her") { Quiet.said.toList() == listOf("The boss mentioned you: Open Fetch to see it") }

            Quiet.said.clear(); val dans = bruno.names("Dan", "look"); until("everybody else reads it") { ada.note(dans) != null && clara.note(dans) != null }; delay(1_000)
            assertFalse("Dan can't see it, so he hears nothing", Quiet.said.any { "mentioned" in it }); assertEquals(0, dan.parts.database.stories().notes(id).size)
        }
    }

    @Test fun `names in comments work from and on a linked computer`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno"); befriend(ada, bruno); knowing(ada, bruno)
            val pc = w.link(ada)
            val id = bruno.parts.stories.post(storyPicture(), 540, 960, "Alps", "", Streaks.DAY, emptyList())
            until("on the computer") { pc.shows(bruno.me).size == 1 }
            suspend fun Account.say(who: String, rest: String) = "@$who $rest".also { t -> parts.stories.comment(id, t, listOf(TagW(parts.stories.taggable(id).first { it.name == who }.tag, 0, who.length + 1))) }
            val one = pc.say("Bruno", "nice")
            until("Bruno is named") { bruno.parts.stories.notes(id).first().any { it.text == one && it.names.singleOrNull()?.me == true } }
            val two = bruno.say("Ada", "thanks")
            until("Ada on both") { listOf(ada, pc).all { a -> a.parts.stories.notes(id).first().any { it.text == two && it.names.singleOrNull()?.me == true } } }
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
