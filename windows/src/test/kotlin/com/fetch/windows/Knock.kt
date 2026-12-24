package com.fetch.windows

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/** By hand: somebody new, without a window, asks to join a server over the real relays. `Knock <home> <name> <code>` */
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
        delay(45_000)
        a.close()
        exitProcess(0)
    }
}
