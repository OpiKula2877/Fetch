package com.fetch.windows

import com.fetch.core.common.bytesOnceFree
import com.fetch.core.call.Media
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Settings that belong to this computer and are the same for every account on it. */
object Computer {
    @Serializable
    data class Ways(
        /** Closing the window leaves Fetch next to the clock, so messages keep coming. */
        val tray: Boolean = true,
        /** Whether that has been explained once. */
        val trayTold: Boolean = false,
        /** Little windows for new messages, and their sound. */
        val popups: Boolean = true,
        val sound: Boolean = true,
        /** The folder the last file was picked from, and how the files there are shown. */
        val folder: String? = null,
        val rows: Boolean = false,
        val order: String = "",
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var file: File? = null
    private val _ways = MutableStateFlow(Ways())
    val ways: StateFlow<Ways> = _ways.asStateFlow()

    fun open(home: File) {
        file = File(home, "computer.json").also { f -> _ways.value = runCatching { json.decodeFromString(Ways.serializer(), f.bytesOnceFree()!!.decodeToString()) }.getOrDefault(Ways()) }
        Media.file = File(home, "devices.properties")
        Updates.open(home)
    }

    fun change(f: (Ways) -> Ways) {
        _ways.value = f(_ways.value)
        runCatching { file?.apply { parentFile.mkdirs() }?.writeText(json.encodeToString(Ways.serializer(), _ways.value)) }
    }

    /** The installed program; null when Fetch was started some other way. */
    val program: String? = System.getProperty("jpackage.app-path")

    /** Whether Windows starts Fetch when somebody signs in. */
    var autostart: Boolean
        get() = runCatching { Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN, NAME) }.getOrDefault(false)
        set(on) {
            runCatching {
                if (on) program?.let { Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN, NAME, "\"$it\" --hidden") }
                else if (autostart) Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN, NAME)
            }
        }

    private const val RUN = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "Fetch"
}
