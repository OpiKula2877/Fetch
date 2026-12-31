package com.fetch.core.designsystem

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.io.File

/** What Fetch runs on. The Windows version has its own copy of this file; screens ask here instead of guessing. */
object Device {
    const val PC = false
    /** As in "stays on this phone". */
    const val NAME = "phone"
    const val SYSTEM = "Android"
    /** Where the key of the database is kept, as in "kept in the Android keystore". */
    const val KEYSTORE = "the Android keystore"
    const val TAP = "Tap"
    const val HOLD = "Hold"

    /** Hands a text to another app. */
    fun share(context: Context, text: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        context.startActivity(Intent.createChooser(send, title))
    }

    /**
     * Puts a copy of a picture or a film into the gallery and says where that is. Null on an old Android, where it takes
     * a permission for all of somebody's files: there they point at a place themselves.
     */
    fun keep(context: Context, file: File, name: String, mime: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val film = mime.startsWith("video")
        val all = context.contentResolver
        val on = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val new = all.insert(
            if (film) MediaStore.Video.Media.getContentUri(on) else MediaStore.Images.Media.getContentUri(on),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${if (film) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES}/Fetch")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        ) ?: error("The gallery didn't take it")
        try {
            (all.openOutputStream(new) ?: error("The gallery didn't take it")).use { to -> file.inputStream().use { it.copyTo(to) } }
            all.update(new, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            // Half of a picture is worse than none.
            runCatching { all.delete(new, null, null) }
            throw e
        }
        return "your gallery"
    }

    fun openNotificationSettings(context: Context) {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
}

/** Something that takes the whole screen until it is closed. What is [secret] stays out of screenshots and recordings. */
@Composable
fun WholeScreen(onDismiss: () -> Unit, secret: Boolean = false, content: @Composable () -> Unit) {
    if (!LocalLocked.current) Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = if (secret) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)) { ClockStaysAway(); BelowClock(content) }
}

/** What a computer's right button does, usually the same as holding a finger on something. A phone has none. */
fun Modifier.rightClick(@Suppress("UNUSED_PARAMETER") run: (() -> Unit)?): Modifier = this
