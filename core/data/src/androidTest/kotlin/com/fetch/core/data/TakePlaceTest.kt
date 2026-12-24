package com.fetch.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fetch.core.common.takePlaceOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Files get their names with it, on the phone's own file system. */
@RunWith(AndroidJUnit4::class)
class TakePlaceTest {
    @Test fun replacesWhatWasThere() {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "take-place").apply { mkdirs() }
        try {
            val part = File(dir, "part").apply { writeText("new") }
            val file = File(dir, "file").apply { writeText("old") }
            assertTrue(part.takePlaceOf(file))
            assertEquals("new", file.readText())
            assertFalse(part.exists())
            assertFalse(part.takePlaceOf(file))
            assertTrue(File(dir, "other").apply { writeText("other") }.takePlaceOf(File(dir, "fresh")))
            assertEquals("other", File(dir, "fresh").readText())
        } finally { dir.deleteRecursively() }
    }
}
