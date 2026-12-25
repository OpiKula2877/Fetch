package android.os

object SystemClock {
    /** Milliseconds nobody can set. */
    @JvmStatic fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000
}
