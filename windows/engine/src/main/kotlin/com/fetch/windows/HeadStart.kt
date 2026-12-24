package com.fetch.windows

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

/**
 * Java reads thousands of small classes whenever it starts. It can keep them ready in one file, which halves the time
 * until the window is there, but such a file is only good for the very place the program lies in. So Fetch makes it
 * once, quietly, after the first start of every version. The installer brought the list of what belongs in it.
 * Without the file everything works, only slower.
 */
object HeadStart {
    /** Blocks for a minute or so. */
    fun prepare(home: File) {
        val folder = File(Computer.program ?: return).parentFile
        // Where Java looks for it, see jvmArgs in windows/build.gradle.kts. A trial with a home of its own has none.
        val done = File(folder.parentFile, "Fetch/start-${Updates.installed}.jsa")
        val list = File(folder, "app/resources/$LIST")
        if (!list.exists() || home.canonicalFile != done.parentFile.canonicalFile) return
        home.listFiles()?.filter { it.name.startsWith("start-") && it != done }?.forEach { it.delete() }
        // The same version installed again has files of its own, and Java would quietly pass the old one over.
        val put = Files.readAttributes(File(folder, "Fetch.exe").toPath(), BasicFileAttributes::class.java).creationTime().toMillis()
        if (done.lastModified() > put) return
        done.delete()
        // Plain names only: the user's folder may be called anything.
        val here = File(home, "native").apply { mkdirs() }
        val copy = list.copyTo(File(here, LIST), overwrite = true)
        val fresh = File(here, "fresh.jsa").apply { delete() }
        val p = ProcessBuilder("cmd", "/c", "start", "", "/b", "/low", "/wait", File(folder, "Fetch.exe").path).directory(here).apply {
            // This one wins over the options the program itself brings, JAVA_TOOL_OPTIONS does not.
            environment()["_JAVA_OPTIONS"] = "-Xshare:dump -XX:SharedClassListFile=$LIST -XX:SharedArchiveFile=${fresh.name}"
            redirectErrorStream(true); redirectOutput(ProcessBuilder.Redirect.DISCARD)
        }.start()
        val ended = p.waitFor(15, TimeUnit.MINUTES)
        copy.delete()
        if (ended && fresh.length() > 1_000_000) Files.move(fresh.toPath(), done.toPath(), StandardCopyOption.ATOMIC_MOVE) else fresh.delete()
    }

    private const val LIST = "classes.lst"
}
