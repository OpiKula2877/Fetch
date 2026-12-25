package com.fetch.core.designsystem

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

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

    fun openNotificationSettings(context: Context) {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
}

/** Something that takes the whole screen until it is closed. What is [secret] stays out of screenshots and recordings. */
@Composable
fun WholeScreen(onDismiss: () -> Unit, secret: Boolean = false, content: @Composable () -> Unit) {
    if (!LocalLocked.current) Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = if (secret) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit), content)
}

/** What a computer's right button does, usually the same as holding a finger on something. A phone has none. */
fun Modifier.rightClick(@Suppress("UNUSED_PARAMETER") run: (() -> Unit)?): Modifier = this
