package com.fetch.core.common

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Gives this file the name of [target], in place of what was there. On Windows that is refused for as long as an
 * antivirus or a backup reads one of the two, so it is tried again for about two seconds.
 */
fun File.takePlaceOf(target: File): Boolean {
    repeat(TRIES) { n ->
        try {
            Files.move(toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            return true
        } catch (e: IOException) {
            if (!exists() || n == TRIES - 1) return false
            Thread.sleep(20L + n * 15)
        }
    }
    return false
}

private const val TRIES = 16
