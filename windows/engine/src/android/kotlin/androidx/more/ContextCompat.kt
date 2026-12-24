package androidx.core.content

import android.content.Context

/** Windows asks for the microphone and the camera by itself, once and for all apps. */
object ContextCompat {
    fun checkSelfPermission(context: Context, permission: String): Int = 0
}
