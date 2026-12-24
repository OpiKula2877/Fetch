package androidx.compose.ui.platform

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf

/** The account whose screens these are. */
val LocalContext = staticCompositionLocalOf<Context> { error("No account here") }
