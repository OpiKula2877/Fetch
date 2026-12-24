package com.fetch.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** What holding a server's picture offers. A server of our [own] is deleted in its settings, not here. */
@Composable
fun ServerSheet(name: String, own: Boolean, onOpen: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    if (asking) return RemoveServerDialog(name, onRemove, onDismiss)
    FetchSheet(onDismiss) {
        ListRow("Open $name", icon = FetchIcons.Servers, onClick = { onDismiss(); onOpen() })
        if (own) ListRow("This server is yours", subtitle = "You can delete it in its settings", icon = FetchIcons.Trash)
        else ListRow("Remove from list", icon = FetchIcons.Leave, destructive = true, onClick = { asking = true })
    }
}

@Composable
fun RemoveServerDialog(name: String, onRemove: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = "Remove $name?",
    text = "You leave the server, and its rooms and history go from this ${Device.NAME}. If its host is off, they hear about it when they're back. To return you need a new invite.",
    confirm = "Remove", destructive = true, onConfirm = onRemove, onDismiss = onDismiss,
)
