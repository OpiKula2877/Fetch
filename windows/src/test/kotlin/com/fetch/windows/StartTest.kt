package com.fetch.windows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** The bubble in the middle of the screen must never outlive what it waits for. Real processes, because it is one that stayed. */
class StartTest {
    private fun start(home: File, classes: String): Process {
        // A command line has no room for eighty paths.
        val args = File(home.parentFile, "${home.name}.txt").apply { writeText("-cp \"${classes.replace('\\', '/')}\""); deleteOnExit() }
        return ProcessBuilder(File(System.getProperty("java.home"), "bin/java.exe").path, "-Dfetch.home=${home.path}", "-Dfetch.nointro=1", "@${args.path}", "com.fetch.windows.Start")
            .redirectErrorStream(true).redirectOutput(File(home, "said.txt")).start()
    }

    private fun home() = kotlin.io.path.createTempDirectory("start").toFile()

    /** Opened a second time while the first copy is busy, so that the bubble is due before the answer comes. */
    @Test fun `a second copy ends, and its bubble with it`() {
        val home = home()
        RandomAccessFile(File(home, "lock"), "rw").use { f ->
            val lock = f.channel.lock()
            val p = start(home, System.getProperty("java.class.path"))
            try {
                assertTrue("the second copy is still there", p.waitFor(20, TimeUnit.SECONDS))
                assertEquals(File(home, "said.txt").readText(), 0, p.exitValue())
                assertTrue("the first copy was asked to show itself", File(home, "show").exists())
            } finally { p.destroyForcibly(); lock.release() }
        }
        home.deleteRecursively()
    }

    /** Nothing of Fetch is there but the bubble itself. */
    @Test fun `a start that breaks ends too, and leaves a note`() {
        val home = home(); val bare = home()
        listOf("Start", "Start\$Face").forEach { n -> val at = "com/fetch/windows/$n.class"; File(bare, at).apply { parentFile.mkdirs() }.writeBytes(Start::class.java.getResourceAsStream("/$at")!!.readBytes()) }
        val p = start(home, bare.path)
        try {
            assertTrue("it is still there", p.waitFor(20, TimeUnit.SECONDS))
            assertEquals(1, p.exitValue())
            val note = File(home, "errors.txt").readText()
            assertTrue(note, "java.lang.NoClassDefFoundError" in note && "com.fetch.windows.Start.main" in note)
        } finally { p.destroyForcibly() }
        home.deleteRecursively(); bare.deleteRecursively()
    }
}
