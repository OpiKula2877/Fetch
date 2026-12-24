package com.fetch.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.win32.StdCallLibrary
import java.awt.Canvas
import java.awt.Container
import java.awt.Frame
import kotlin.concurrent.thread

private interface Ask : StdCallLibrary {
    fun SendMessageW(w: HWND, msg: Int, wp: WPARAM, lp: LPARAM): LRESULT
    fun GetWindowRect(w: HWND, r: RECT): Boolean
    fun GetClientRect(w: HWND, r: RECT): Boolean
    fun GetDpiForWindow(w: HWND): Int
}

/** Opens the real window for a moment and asks its frame what is where. Run by hand, with `-Dfetch.home` somewhere else. */
fun main() {
    thread {
        val began = java.lang.management.ManagementFactory.getRuntimeMXBean().startTime
        fun age() = System.currentTimeMillis() - began
        while (Frame.getFrames().none { it.isVisible && it.title == "Fetch" }) Thread.sleep(20)
        println("window after ${age()} ms")
        val user = Native.load("user32", Ask::class.java)
        val frame = Frame.getFrames().first { it.isVisible && it.title == "Fetch" }
        fun canvas(c: Container): Canvas? = c.components.firstNotNullOfOrNull { if (it is Canvas) it else (it as? Container)?.let(::canvas) }
        val top = HWND(Pointer(Native.getComponentID(frame)))
        val child = HWND(Pointer(Native.getComponentID(canvas(frame)!!)))
        fun bar(): Boolean {
            val r = RECT().also { user.GetWindowRect(top, it) }
            return user.SendMessageW(top, 0x84, WPARAM(0), LPARAM(((r.top + 22L) shl 16) or (r.left + 380L))).toInt() == 2
        }
        val end = age() + 15_000
        while (!bar() && age() < end) Thread.sleep(20)
        println("title bar after ${age()} ms")
        fun ask(what: String) {
            val r = RECT().also { user.GetWindowRect(top, it) }
            val c = RECT().also { user.GetClientRect(top, it) }
            println("$what: window ${r.left},${r.top} ${r.right - r.left}x${r.bottom - r.top}, inside ${c.right}x${c.bottom}, canvas ${canvas(frame)!!.width}x${canvas(frame)!!.height}, insets ${frame.insets}")
            val k = user.GetDpiForWindow(top) / 96f
            val w = (r.right - r.left) / k
            listOf(Triple("free bar", 300f, 18f), Triple("close", w - 30, 18f), Triple("top edge", 300f, 1f), Triple("inside", 300f, 300f), Triple("left border", 2f, 300f)).forEach { (n, x, y) ->
                val lp = LPARAM((((r.top + (y * k).toInt()).toLong() and 0xFFFF) shl 16) or ((r.left + (x * k).toInt()).toLong() and 0xFFFF))
                println("  $n: window ${user.SendMessageW(top, 0x84, WPARAM(0), lp)} canvas ${user.SendMessageW(child, 0x84, WPARAM(0), lp)}")
            }
        }
        System.gc(); Thread.sleep(300)
        ask("floating")
        frame.extendedState = Frame.MAXIMIZED_BOTH; Thread.sleep(1500); ask("maximized")
        frame.extendedState = Frame.NORMAL; Thread.sleep(1500); ask("back")
        Runtime.getRuntime().halt(0)
    }
    main(emptyArray())
}
