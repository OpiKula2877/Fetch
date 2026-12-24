package com.fetch.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.ListRow

/** A phone has one microphone and picks the speaker during the call. Computers have a file of the same name with a choice in it. */
@Composable
internal fun CallDevices() = Unit

/** What Android itself decides about notifications. On a computer Fetch has to ask about all of it. */
@Composable
internal fun SystemNotifications() {
    val context = LocalContext.current
    Group {
        ListRow("Sounds and channels", subtitle = "Android notification settings", icon = FetchIcons.Sliders, onClick = { Device.openNotificationSettings(context) })
    }
}
