package com.fetch.windows

import androidx.activity.compose.BackStack
import androidx.activity.compose.LocalBackStack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.LocalModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import com.fetch.core.designsystem.FetchTheme
import com.fetch.core.designsystem.tintOrNull
import java.awt.GraphicsEnvironment

/** Where a window of this size goes to stand in the corner above the taskbar. */
fun corner(size: DpSize): WindowPosition {
    val free = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    return WindowPosition.Absolute((free.x + free.width).dp - size.width, (free.y + free.height).dp - size.height)
}

/** What [account]'s own look and models need around them, for the small windows beside the main one. */
@Composable
fun Frame(account: Account, back: BackStack = remember { BackStack() }, content: @Composable () -> Unit) {
    val settings by remember(account) { account.parts.settings.settings }.collectAsStateWithLifecycle(null)
    val s = settings ?: return
    val animated = remember { Win.animations() }
    FetchTheme(Color(s.accent), s.accent2.tintOrNull(), s.tone, s.textScale / 100f, s.motion && animated) {
        CompositionLocalProvider(
            LocalContext provides account.context, LocalModels provides account.models, LocalBackStack provides back,
            LocalViewModelStoreOwner provides account.screens, content = content,
        )
    }
}
