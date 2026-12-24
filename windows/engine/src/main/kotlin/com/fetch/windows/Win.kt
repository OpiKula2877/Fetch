package com.fetch.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary

/** Small questions for Windows itself. */
object Win {
    @Suppress("FunctionName")
    private interface User32 : StdCallLibrary { 
        fun SystemParametersInfoW(action: Int, param: Int, value: IntByReference, flags: Int): Boolean
        fun IsWindow(w: Pointer): Boolean
        fun GetForegroundWindow(): Pointer?
        fun AllowSetForegroundWindow(process: Int): Boolean
        fun GetWindowThreadProcessId(w: Pointer, id: IntByReference): Int
    }

    private val user32 by lazy { Native.load("user32", User32::class.java) }

    /** Whether animations are on in Windows' accessibility settings. */
    fun animations(): Boolean = runCatching {
        val on = IntByReference(1)
        !user32.SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION, 0, on, 0) || on.value != 0
    }.getOrDefault(true)

    /** Whether Windows is saving the battery right now. */
    fun savesPower(): Boolean = runCatching {
        // Twelve bytes; the fourth says whether battery saver is on.
        val status = com.sun.jna.Memory(12); status.clear()
        kernel32.GetSystemPowerStatus(status) && status.getByte(3).toInt() == 1
    }.getOrDefault(false)

    @Suppress("FunctionName")
    private interface Kernel32 : StdCallLibrary { fun GetSystemPowerStatus(status: Pointer): Boolean }

    private val kernel32 by lazy { Native.load("kernel32", Kernel32::class.java) }

    /** Windows lets only a program somebody has just started come to the front. This one hands that over to the Fetch that already runs. */
    fun letOthersInFront() { runCatching { user32.AllowSetForegroundWindow(ANYBODY) } }

    fun exists(window: Long): Boolean = runCatching { user32.IsWindow(Pointer(window)) }.getOrDefault(true)

    /** Whether the window is one of Fetch's. */
    fun ours(window: Long): Boolean = runCatching {
        val id = IntByReference(); user32.GetWindowThreadProcessId(Pointer(window), id)
        id.value.toLong() == ProcessHandle.current().pid()
    }.getOrDefault(false)

    /** Whether the user is in one of Fetch's windows, also one that Windows drew for it, such as the choice of a file. */
    fun inFront(): Boolean = runCatching { user32.GetForegroundWindow()?.let { ours(Pointer.nativeValue(it)) } }.getOrNull() ?: false

    /** Whether little windows are welcome: not over a game, a film, a talk, or in the hour Windows keeps quiet. */
    fun undisturbed(): Boolean = runCatching { val s = IntByReference(); shell32.SHQueryUserNotificationState(s) != 0 || s.value == QUNS_ACCEPTS || s.value == QUNS_APP }.getOrDefault(true)

    /** Whether somebody could be looking: not while the computer is locked. */
    fun present(): Boolean = runCatching { val s = IntByReference(); shell32.SHQueryUserNotificationState(s) != 0 || s.value != QUNS_NOT_PRESENT }.getOrDefault(true)

    @Suppress("FunctionName")
    private interface Shell32 : StdCallLibrary { fun SHQueryUserNotificationState(state: IntByReference): Int }

    private val shell32 by lazy { Native.load("shell32", Shell32::class.java) }
    private const val ANYBODY = -1
    private const val QUNS_NOT_PRESENT = 1
    private const val QUNS_ACCEPTS = 5
    private const val QUNS_APP = 7
    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
}
