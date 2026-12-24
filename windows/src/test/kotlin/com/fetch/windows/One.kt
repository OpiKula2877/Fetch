package com.fetch.windows

import org.junit.runner.JUnitCore
import org.junit.runner.Request
import kotlin.system.exitProcess

/** Runs one test by name, so that several can run next to each other: `One <class> <part of the name>`. */
fun main(args: Array<String>) {
    val of = Class.forName("com.fetch.windows.${args[0]}")
    val name = of.methods.map { it.name }.first { args[1] in it }
    val r = JUnitCore().run(Request.method(of, name))
    r.failures.forEach { println(it.trace.lines().filterNot { l -> Regex("^\\s*at (java|jdk|kotlin|org\\.junit|androidx)").containsMatchIn(l) }.take(14).joinToString("\n")) }
    println((if (r.wasSuccessful()) "OK" else "FAILED") + " $name ${r.runTime} ms")
    exitProcess(if (r.wasSuccessful()) 0 else 1)
}
