package com.fetch.windows

import com.fetch.core.data.engine.EngineTrace

fun traceIfAsked() {
    if (System.getProperty("fetch.trace") != "true") return
    EngineTrace.enabled = true
    android.util.Log.sink = { tag, text -> println("${System.currentTimeMillis() % 1_000_000} $tag $text") }
}

/** By hand: the real program, saying what it sends and gets. Needs `-Dfetch.trace=true` and `-Dfetch.home`. */
object Traced {
    @JvmStatic fun main(args: Array<String>) {
        traceIfAsked()
        Class.forName("com.fetch.windows.Start").getMethod("main", Array<String>::class.java).invoke(null, args)
    }
}
