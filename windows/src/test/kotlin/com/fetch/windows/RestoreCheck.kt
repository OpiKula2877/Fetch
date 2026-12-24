package com.fetch.windows

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/** By hand: opens a backup made on a real phone and says what is in it, without going online. `RestoreCheck <home> <file> <password>` */
object RestoreCheck {
    @JvmStatic fun main(args: Array<String>): Unit = runBlocking {
        val folder = File(args[0], "accounts/restored")
        var a = Account("restored", folder, Quiet)
        println("wrong password: " + runCatching { a.parts.backup.restore("not this one", File(args[1]).inputStream()) }.exceptionOrNull()?.message)
        a.parts.backup.restore(args[2], File(args[1]).inputStream())
        a.close()
        a = Account("restored", folder, Quiet)
        println("name: " + a.parts.identity.identity.value?.profile?.displayName)
        a.parts.chats.conversations().first().forEach { c -> println("${c.title}: ${a.texts(c.id)}") }
        a.close()
        exitProcess(0)
    }
}
