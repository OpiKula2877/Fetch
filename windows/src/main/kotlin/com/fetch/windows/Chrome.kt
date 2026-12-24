package com.fetch.windows

import com.sun.jna.CallbackReference
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.POINT
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Canvas
import java.awt.Component
import java.awt.Container
import java.awt.Window

/**
 * Lets the app draw its own title bar in a window that otherwise stays Windows' own: it still snaps to the edges,
 * has its shadow, and is moved and resized the usual way.
 */
@Suppress("FunctionName", "SpellCheckingInspection")
class Chrome(private val window: Window) {
    private interface WindowProc : StdCallLibrary.StdCallCallback { fun callback(w: HWND, msg: Int, wp: WPARAM, lp: LPARAM): LRESULT }

    private interface User32 : StdCallLibrary {
        fun GetWindowLongPtrW(w: HWND, index: Int): Pointer?
        fun SetWindowLongPtrW(w: HWND, index: Int, proc: Pointer): Pointer?
        fun CallWindowProcW(before: Pointer, w: HWND, msg: Int, wp: WPARAM, lp: LPARAM): LRESULT
        fun SetWindowPos(w: HWND, after: HWND?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
        fun ScreenToClient(w: HWND, p: POINT): Boolean
        fun GetClientRect(w: HWND, r: RECT): Boolean
        fun IsZoomed(w: HWND): Boolean
        fun GetDpiForWindow(w: HWND): Int
        fun GetSystemMetricsForDpi(index: Int, dpi: Int): Int
    }

    private interface Dwm : StdCallLibrary { fun DwmSetWindowAttribute(w: HWND, what: Int, value: IntByReference, size: Int): Int }

    /** Whether the point, in pixels of the window's inside, is a free piece of the title bar. */
    var free: (x: Int, y: Int) -> Boolean = { _, _ -> false }

    private lateinit var top: HWND

    fun install() {
        top = handle(window)
        val dark = IntByReference(1)
        runCatching { dwm.DwmSetWindowAttribute(top, DARK, dark, 4) }
        runCatching { dwm.DwmSetWindowAttribute(top, BORDER_COLOR, IntByReference(0x1F1F1F), 4) }
        hook(top) { before, w, msg, wp, lp ->
            when (msg) {
                WM_NCCALCSIZE -> if (wp.toLong() == 0L) null else {
                    // Windows works out the borders as always, and then the bar on top goes to us. Maximized, the border hangs over the screen's edge.
                    val rect = Pointer(lp.toLong())
                    val y = rect.getInt(4)
                    val r = user.CallWindowProcW(before, w, msg, wp, lp)
                    rect.setInt(4, y + if (user.IsZoomed(w)) border(w) else 0)
                    r
                }
                WM_NCHITTEST -> {
                    val r = user.CallWindowProcW(before, w, msg, wp, lp)
                    if (r.toInt() == HTCLIENT) hit(lp)?.let { LRESULT(it.toLong()) } ?: r else r
                }
                else -> null
            }
        }
        canvases(window).forEach { canvas ->
            hook(handle(canvas)) { _, _, msg, _, lp -> if (msg == WM_NCHITTEST && hit(lp) != null) LRESULT(HTTRANSPARENT) else null }
        }
        user.SetWindowPos(top, null, 0, 0, 0, 0, SWP_FRAMECHANGED or SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE)
    }

    /** What the window should answer for a point, or null where the app itself is. */
    private fun hit(lp: LPARAM): Int? {
        val v = lp.toLong()
        val p = POINT((v and 0xFFFF).toShort().toInt(), ((v shr 16) and 0xFFFF).toShort().toInt())
        user.ScreenToClient(top, p)
        val r = RECT().also { user.GetClientRect(top, it) }
        val edge = border(top) / 2
        if (!user.IsZoomed(top) && p.y in 0 until edge) return when { p.x < edge * 2 -> HTTOPLEFT; p.x >= r.right - edge * 2 -> HTTOPRIGHT; else -> HTTOP }
        return if (free(p.x, p.y)) HTCAPTION else null
    }

    private fun border(w: HWND): Int { val dpi = user.GetDpiForWindow(w); return user.GetSystemMetricsForDpi(SM_CYSIZEFRAME, dpi) + user.GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi) }

    private fun hook(w: HWND, answer: (before: Pointer, w: HWND, msg: Int, wp: WPARAM, lp: LPARAM) -> LRESULT?) {
        lateinit var before: Pointer
        val proc = object : WindowProc {
            override fun callback(w: HWND, msg: Int, wp: WPARAM, lp: LPARAM): LRESULT =
                (runCatching { answer(before, w, msg, wp, lp) }.getOrNull() ?: user.CallWindowProcW(before, w, msg, wp, lp))
                    .also { if (msg == WM_NCDESTROY) living -= w.pointer }
        }
        living[w.pointer] = proc
        // Asked for first: a message may arrive the moment the new one is in place.
        before = user.GetWindowLongPtrW(w, GWLP_WNDPROC) ?: return
        user.SetWindowLongPtrW(w, GWLP_WNDPROC, CallbackReference.getFunctionPointer(proc))
    }

    private companion object {
        // Windows calls these for as long as the window lives. Once Java collects one, it answers 0 to everything.
        val living = java.util.concurrent.ConcurrentHashMap<Pointer, WindowProc>()

        val user: User32 by lazy { Native.load("user32", User32::class.java) }
        val dwm: Dwm by lazy { Native.load("dwmapi", Dwm::class.java) }

        fun handle(c: Component) = HWND(Pointer(Native.getComponentID(c)))
        fun canvases(c: Container): List<Canvas> = c.components.flatMap { if (it is Canvas) listOf(it) else if (it is Container) canvases(it) else emptyList() }

        const val GWLP_WNDPROC = -4
        const val WM_NCDESTROY = 0x82
        const val WM_NCCALCSIZE = 0x83
        const val WM_NCHITTEST = 0x84
        const val HTTRANSPARENT = -1L
        const val HTCLIENT = 1
        const val HTCAPTION = 2
        const val HTTOP = 12
        const val HTTOPLEFT = 13
        const val HTTOPRIGHT = 14
        const val SM_CYSIZEFRAME = 33
        const val SM_CXPADDEDBORDER = 92
        const val DARK = 20
        const val BORDER_COLOR = 34
        const val SWP_NOSIZE = 1
        const val SWP_NOMOVE = 2
        const val SWP_NOZORDER = 4
        const val SWP_NOACTIVATE = 16
        const val SWP_FRAMECHANGED = 32
    }
}
