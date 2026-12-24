package com.fetch.windows

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/** By hand: puts an account that talks to nobody into a home, for trials of the built program. `Seed <home> [relay] [backdrop]` */
object Seed {
    @JvmStatic fun main(args: Array<String>): Unit = runBlocking {
        val a = Account("trial", File(args[0], "accounts/trial"), Quiet)
        a.parts.settings.update { old -> old.copy(relays = listOf(args.getOrElse(1) { "ws://127.0.0.1:9" }), scene = args.getOrElse(2) { old.scene }) }
        a.parts.identity.create("Trial")
        a.parts.engine.openSaved().let { a.parts.engine.sendText(it, "Written before the update") }
        a.close()
        exitProcess(0)
    }
}
