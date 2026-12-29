package com.fetch.windows

import com.fetch.core.data.Notifier
import com.fetch.core.data.engine.EngineTrace
import com.fetch.core.model.MessageKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files

object Quiet : Notifier {
    override fun message(conversationId: String, title: String, text: String, avatar: ByteArray?, thread: String?) = Unit
    override fun contactRequest(contactId: String, name: String) = Unit
    override fun joinRequest(serverId: String, serverName: String, name: String) = Unit
    override fun serverNews(serverId: String, title: String, text: String) = Unit
    /** What was said about stories and photos of the day. */
    val said = java.util.concurrent.CopyOnWriteArrayList<String>()
    override fun story(id: String, title: String, text: String, heart: Boolean) { said += "$title: $text" }
    override fun cancelStory(id: String, hearts: Boolean) = Unit
    override fun cancel(conversationId: String) = Unit
    override fun cancelServer(serverId: String) = Unit
}

/** Accounts in folders of their own, talking through a relay in memory. */
class World : AutoCloseable {
    val relay = TestRelay()
    private val root: File = Files.createTempDirectory("fetch-test").toFile()
    private val open = HashMap<String, Account>()

    init {
        traceIfAsked()
    }

    fun folder(name: String) = File(root, name)

    /** Opens the account in the folder called [name], making it when it is new. */
    fun account(name: String, start: Boolean = true): Account = runBlocking {
        val a = Account(name, folder(name), Quiet)
        open[name] = a
        a.parts.engine.renewPause = 0
        a.parts.cards.peek = { null }
        a.parts.settings.update { it.copy(relays = listOf(relay.url), blossomServer = relay.media) }
        if (!a.parts.identity.hasIdentity) a.parts.identity.create(name)
        if (start) { a.start(); until("$name connected") { a.parts.engine.connected.value } }
        a
    }

    /** An account that isn't anybody's yet. */
    fun empty(name: String): Account = Account(name, folder(name), Quiet).also { open[name] = it; it.parts.engine.renewPause = 0; it.start() }

    /** The same account after its device was switched off. */
    fun reopen(name: String): Account = empty(name)

    private val desks = mutableListOf<Desk>()

    /** A whole computer with one account on it. */
    fun desk(name: String): Desk = runBlocking {
        val d = Desk(folder("desk-$name"), { Quiet })
        desks += d
        settle(d.current.value!!, name)
        d
    }

    suspend fun settle(a: Account, name: String) {
        a.parts.engine.renewPause = 0
        a.parts.cards.peek = { null }
        a.parts.settings.update { it.copy(relays = listOf(relay.url), blossomServer = relay.media) }
        a.parts.identity.create(name)
        until("$name connected") { a.parts.engine.connected.value }
    }

    fun close(name: String) { open.remove(name)?.close() }

    fun copy(from: String, to: String) { folder(to).deleteRecursively(); folder(from).copyRecursively(folder(to), overwrite = true) }

    override fun close() {
        desks.forEach { it.close() }
        open.values.forEach { it.close() }
        relay.close()
        root.deleteRecursively()
    }
}

val Account.me: String get() = parts.identity.identity.value!!.id

suspend fun until(what: String, seconds: Int = 20, check: suspend () -> Boolean) {
    // -Dfetch.patience=5 for a computer that is busy with something else: slow is not the same as stuck.
    val end = System.currentTimeMillis() + seconds * 1000 * (Integer.getInteger("fetch.patience") ?: 1)
    if (System.getProperty("fetch.trace") == "true") println("${System.currentTimeMillis() % 1_000_000} waiting for $what")
    while (!check()) { if (System.currentTimeMillis() > end) { whoWaits(); throw AssertionError("Waited $seconds s for: $what") }; delay(50) }
}

/** What everything is waiting for. Needs -Dfetch.trace=true and the coroutines library as a -javaagent. */
private fun whoWaits() {
    if (System.getProperty("fetch.trace") != "true") return
    runCatching {
        val probes = Class.forName("kotlinx.coroutines.debug.internal.DebugProbesImpl")
        probes.getMethod("dumpCoroutines", java.io.PrintStream::class.java).invoke(probes.getField("INSTANCE").get(null), System.out)
    }
    Thread.getAllStackTraces().forEach { (t, stack) -> if (stack.any { "fetch" in it.className }) println("THREAD ${t.name} ${t.state}\n" + stack.take(25).joinToString("\n") { "    $it" }) }
}

/** Two accounts become contacts, the way people do it. Returns their chats: [a]'s and [b]'s. */
suspend fun befriend(a: Account, b: Account): Pair<String, String> {
    val theirs = b.parts.identity.identity.value!!
    a.parts.engine.sendContactRequest(theirs.contactCode, theirs.contactPassword)
    until("the request") { b.parts.database.contacts().get(a.me) != null }
    b.parts.engine.acceptContact(a.me)
    until("the accept") { a.parts.database.contacts().get(b.me)?.state == "ACCEPTED" }
    return a.parts.engine.openDirect(b.me) to b.parts.engine.openDirect(a.me)
}

suspend fun Account.texts(conversation: String): List<String> = parts.chats.timeline(conversation).first().filter { it.kind != MessageKind.SYSTEM }.map { it.body }
