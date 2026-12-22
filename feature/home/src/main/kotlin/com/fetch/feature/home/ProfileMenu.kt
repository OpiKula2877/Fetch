package com.fetch.feature.home

import com.fetch.core.model.ProfileLook
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.designsystem.tint
import com.fetch.core.designsystem.ProfilePicture
import com.fetch.core.designsystem.NameText
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fetch.core.data.LocalIdentity
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.rgbSplit
import com.fetch.core.model.PresenceStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class MenuTarget { PROFILE, SAVED, SHARE_CODE, SETTINGS, PRIVACY, APPEARANCE, RELAYS, ABOUT }

/**
 * The top-right avatar. A tap makes it wobble on a spring with a brief chromatic
 * split (the intro's glitch, in miniature) and then opens the profile menu.
 */
@Composable
fun AvatarButton(me: LocalIdentity?, onOpen: () -> Unit) {
    val rotation = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }
    val split = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .padding(end = 8.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button) {
                scope.launch {
                    launch {
                        rotation.animateTo(0f, keyframes {
                            durationMillis = 520
                            -14f at 70; 11f at 160; -7f at 250; 4f at 340; -1.5f at 430
                        })
                    }
                    launch {
                        scale.animateTo(0.86f, tween(70))
                        scale.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessMedium))
                    }
                    launch {
                        split.snapTo(5f)
                        split.animateTo(0f, tween(380, easing = FastOutSlowInEasing))
                    }
                    delay(170)
                    onOpen()
                }
            }
            .padding(6.dp)
            .semantics { contentDescription = "Profile and settings" }
            .testTag("avatar"),
    ) {
        Avatar(
            me?.profile?.displayName ?: "?",
            me?.profile?.avatar,
            size = 30.dp,
            modifier = Modifier
                .graphicsLayer { rotationZ = rotation.value; scaleX = scale.value; scaleY = scale.value }
                .rgbSplit(split.value),
            presence = me?.profile?.status,
        )
    }
}

@Composable
fun ProfileMenu(
    me: LocalIdentity?,
    relays: RelaySummary,
    hasPin: Boolean,
    onStatus: (PresenceStatus) -> Unit,
    onPick: (MenuTarget) -> Unit,
    onLock: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Fetch.colors
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.testTag("profile_menu")) {
            val p = me?.profile
            val look = p?.look ?: ProfileLook()
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                ProfilePicture(p?.displayName ?: "?", p?.avatar, motion = p?.motion, look = look, size = 48.dp, presence = p?.status)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    NameText(p?.displayName ?: "", Fetch.type.title, first = look.accent.tint(c.text), second = look.accent2.tintOrNull())
                    Text(me?.id?.take(16)?.chunked(4)?.joinToString(" ") ?: "", style = Fetch.type.meta, color = c.textMuted)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(PresenceStatus.ONLINE to "Online", PresenceStatus.IDLE to "Idle", PresenceStatus.DND to "Busy", PresenceStatus.INVISIBLE to "Invisible")
                    .forEach { (s, label) -> Pill(label, me?.profile?.status == s, { onStatus(s) }) }
            }
            Hairline(Modifier.padding(top = 8.dp))
            val items = buildList {
                add(Triple("My profile", FetchIcons.User, MenuTarget.PROFILE))
                add(Triple("Saved messages", FetchIcons.Bookmark, MenuTarget.SAVED))
                add(Triple("Share code & password", FetchIcons.Qr, MenuTarget.SHARE_CODE))
                add(Triple("Settings", FetchIcons.Sliders, MenuTarget.SETTINGS))
                add(Triple("Privacy & security", FetchIcons.Shield, MenuTarget.PRIVACY))
                add(Triple("Appearance", FetchIcons.Contrast, MenuTarget.APPEARANCE))
                add(Triple("Relays", FetchIcons.Relay, MenuTarget.RELAYS))
                add(Triple("About Fetch", FetchIcons.Info, MenuTarget.ABOUT))
            }
            items.forEachIndexed { i, (label, icon, target) ->
                Staggered(i) {
                    ListRow(
                        label,
                        icon = icon,
                        onClick = { onPick(target) },
                        trailing = if (target == MenuTarget.RELAYS) ({
                            Text("${relays.connected}/${relays.total}", style = Fetch.type.meta, color = if (relays.connected > 0) c.text else c.danger)
                        }) else null,
                    )
                }
            }
            if (hasPin) {
                Staggered(items.size) { ListRow("Lock now", icon = FetchIcons.Lock, onClick = onLock) }
            }
        }
    }
}

/** Menu lines arrive one after another, like output being printed. */
@Composable
private fun Staggered(index: Int, content: @Composable () -> Unit) {
    val alpha = remember { Animatable(0f) }
    val dy = remember { Animatable(10f) }
    LaunchedEffect(Unit) {
        delay(40L + index * 32L)
        launch { alpha.animateTo(1f, tween(200)) }
        dy.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f))
    }
    Box(Modifier.graphicsLayer { this.alpha = alpha.value; translationY = dy.value * density }) { content() }
}
