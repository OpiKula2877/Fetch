package com.fetch.feature.conversation

import android.net.Uri
import androidx.compose.ui.Modifier

// What only a computer has: a keyboard with an Enter key to send with, and files that are dragged or pasted in.

internal fun Modifier.deskKeys(@Suppress("UNUSED_PARAMETER") onSend: () -> Unit, @Suppress("UNUSED_PARAMETER") onTab: () -> Boolean, @Suppress("UNUSED_PARAMETER") onFile: (Uri) -> Unit): Modifier = this

internal fun Modifier.takesFiles(@Suppress("UNUSED_PARAMETER") onFile: (Uri) -> Unit): Modifier = this
