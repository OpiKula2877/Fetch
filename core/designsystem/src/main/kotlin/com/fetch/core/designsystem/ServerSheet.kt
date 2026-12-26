package com.fetch.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** What holding a server's picture offers. A server of our [own] is turned off and on here, and deleted in its settings. Somebody else's that is [free] can be kept going by us. */
@Composable
fun ServerSheet(name: String, own: Boolean, onOpen: () -> Unit, onRemove: () -> Unit, paused: Boolean, backup: String?, onPause: (Boolean) -> Unit, free: Boolean = false, standing: Boolean = false, onStand: (Boolean) -> Unit = {}, onDismiss: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    if (asking) return if (own) TurnOffDialog(name, backup, { onPause(true) }, onDismiss) else RemoveServerDialog(name, onRemove, onDismiss)
    FetchSheet(onDismiss) {
        ListRow("Open $name", icon = FetchIcons.Servers, onClick = { onDismiss(); onOpen() })
        if (own) ListRow(if (paused) "Turn on" else "Turn off", icon = FetchIcons.Power, onClick = { if (paused) { onDismiss(); onPause(false) } else asking = true })
        if (free) ListRow("Host it", subtitle = "Its host is away. You keep it going on this ${Device.NAME}", icon = FetchIcons.Power, onClick = { onDismiss(); onStand(true) })
        if (standing) ListRow("Stop hosting", icon = FetchIcons.Power, onClick = { onDismiss(); onStand(false) })
        if (own) ListRow("This server is yours", subtitle = "You can delete it in its settings", icon = FetchIcons.Trash)
        else ListRow("Remove from list", icon = FetchIcons.Leave, destructive = true, onClick = { asking = true })
    }
}

/** [backup] is the name of somebody whose device takes over, if there is one. */
@Composable
fun TurnOffDialog(name: String, backup: String?, onOff: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = "Turn $name off?",
    text = if (backup != null) "It stops running here, and $backup's device takes over as the backup host. You can turn it on again any time."
    else "It stops running in the background. Its bots are quiet, and what members write waits until you turn it on again. A member can keep it going meanwhile.",
    confirm = "Turn off", onConfirm = onOff, onDismiss = onDismiss,
)

@Composable
fun RemoveServerDialog(name: String, onRemove: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = "Remove $name?",
    text = "You leave the server, and its rooms and history go from this ${Device.NAME}. If its host is off, they hear about it when they're back. To return you need a new invite.",
    confirm = "Remove", destructive = true, onConfirm = onRemove, onDismiss = onDismiss,
)
