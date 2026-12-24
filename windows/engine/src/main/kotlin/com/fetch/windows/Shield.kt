package com.fetch.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window

/** Takes Fetch's windows out of screenshots and recordings for as long as somebody asks for it. */
object Shield {
    @Suppress("FunctionName")
    private interface User32 : StdCallLibrary { fun SetWindowDisplayAffinity(window: WinDef.HWND, affinity: Int): Boolean }

    private val user32 by lazy { Native.load("user32", User32::class.java) }
    private var raised = 0
    val up: Boolean get() = raised > 0

    fun raise() { if (raised++ == 0) apply() }
    fun lower() { if (--raised == 0) apply() }

    /** Also for windows that opened in the meantime. */
    fun apply() = Window.getWindows().filter { it.isDisplayable }.forEach { w ->
        runCatching { user32.SetWindowDisplayAffinity(WinDef.HWND(Pointer(Native.getWindowID(w))), if (raised > 0) EXCLUDE else 0) }
    }

    private const val EXCLUDE = 0x11
}
