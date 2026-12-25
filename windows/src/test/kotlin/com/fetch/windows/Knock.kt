package com.fetch.windows

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/** By hand: somebody new, without a window, asks to join a server over the real relays. `Knock <home> <name> <code> [minutes]` stays and tells what it sees of the server. */
object Knock {
    @JvmStatic fun main(args: Array<String>): Unit = runBlocking {
        traceIfAsked()
        val a = Account("guest", File(args[0], "accounts/guest"), Quiet)
        a.parts.identity.create(args[1])
        a.start()
        while (!a.parts.engine.connected.value) delay(200)
        delay(3_000)
        a.parts.servers.join(args[2])
        println("knocked")
        val until = System.currentTimeMillis() + (args.getOrNull(3)?.toLong()?.times(60_000) ?: 45_000)
        var last = ""; var said = false
        while (System.currentTimeMillis() < until) {
            val v = a.parts.servers.servers().first().firstOrNull()
            val now = "${v?.name} ${v?.status} online=${v?.hostOnline} off=${v?.paused}"
            if (now != last) { println("${java.time.LocalTime.now().withNano(0)} $now"); last = now }
            // Something to wait for the host while the server is off.
            if (v?.paused == true && !said) { said = true; val room = a.parts.servers.server(v.id).first()!!.rooms.first().conversationId; a.parts.engine.sendText(room, "written while it was off") }
            delay(500)
        }
        a.close()
        exitProcess(0)
    }
}
