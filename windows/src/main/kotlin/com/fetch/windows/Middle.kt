package com.fetch.windows

import androidx.compose.foundation.layout.padding
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.scenery
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.savedstate.read
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.LocalBackShown
import com.fetch.core.designsystem.LocalOpenSides
import com.fetch.feature.contacts.AddContactScreen
import com.fetch.feature.contacts.ContactDetailScreen
import com.fetch.feature.contacts.GroupInfoScreen
import com.fetch.feature.contacts.MyCodeScreen
import com.fetch.feature.contacts.PickContactsScreen
import com.fetch.feature.contacts.PickMode
import com.fetch.feature.conversation.ConversationScreen
import com.fetch.feature.servers.CreateServerScreen
import com.fetch.feature.servers.ForumScreen
import com.fetch.feature.servers.JoinServerScreen
import com.fetch.feature.servers.ServerPage
import com.fetch.feature.servers.ServerSettingsScreen
import com.fetch.feature.settings.SettingsPage
import com.fetch.feature.settings.SettingsScreen

/** What the screens in the middle ask of the window around them. */
class Around(
    val call: (conversationId: String, video: Boolean) -> Unit,
    /** Opens who is in the chat, in its column if there is room for one. False when there isn't. */
    val details: () -> Boolean,
    val showServer: (String) -> Unit,
    val previewIntro: () -> Unit,
    val erased: () -> Unit,
    val say: (String) -> Unit,
    /** The window is so narrow that one column has it to itself, as on a phone. */
    val single: Boolean,
)

fun NavBackStackEntry.text(name: String): String? = arguments?.read { getStringOrNull(name) }

fun NavHostController.back() { if (previousBackStackEntry != null) popBackStack() }

/** Opens something from the list: it replaces whatever is in the middle instead of stacking up on it. */
fun NavHostController.show(path: String) = navigate(path) { popUpTo(Paths.NOTHING); launchSingleTop = true }

private fun text(name: String) = navArgument(name) { type = NavType.StringType }
private fun maybe(name: String) = navArgument(name) { type = NavType.StringType; nullable = true; defaultValue = null }

@Composable
fun Middle(nav: NavHostController, around: Around) {
    /** Forms and lists stay as wide as one can comfortably read. */
    fun NavGraphBuilder.page(route: String, vararg arguments: NamedNavArgument, wide: Boolean = false, content: @Composable (NavBackStackEntry) -> Unit) = composable(route, arguments.toList()) { entry ->
        // The first screen after the empty one was opened from the list next to it, so there is nothing to go back to.
        val first = nav.previousBackStackEntry?.destination?.route == Paths.NOTHING && nav.currentBackStackEntry?.id == entry.id
        CompositionLocalProvider(LocalBackShown provides (around.single || !first)) {
            BoxWithConstraints(Modifier.fillMaxSize().scenery(quiet = true), contentAlignment = Alignment.TopCenter) {
                CompositionLocalProvider(LocalOpenSides provides (!wide && maxWidth > 680.dp)) {
                    Box(if (wide) Modifier.fillMaxSize() else Modifier.widthIn(max = 640.dp).fillMaxSize()) { content(entry) }
                }
            }
        }
    }
    val back: () -> Unit = { nav.back() }
    NavHost(
        nav, Paths.NOTHING,
        enterTransition = { slideInHorizontally(tween(200, easing = FastOutSlowInEasing)) { it / 40 } + fadeIn(tween(160)) },
        exitTransition = { fadeOut(tween(90)) },
        popEnterTransition = { fadeIn(tween(160)) },
        popExitTransition = { fadeOut(tween(90)) },
    ) {
        composable(Paths.NOTHING) { Nothing() }
        page(Paths.CONVERSATION, text("conversationId"), maybe("at"), wide = true) {
            ConversationScreen(
                onBack = back,
                onCall = around.call,
                onOpenThread = { conv, root -> nav.navigate(Paths.thread(conv, root)) },
                onOpenInfo = { group, id ->
                    if (!around.details()) {
                        val server = Paths.serverOf(id)
                        if (server != null) nav.navigate(Paths.server(server, ServerPage.MEMBERS, null)) else if (id.isNotEmpty()) nav.navigate(if (group) Paths.group(id) else Paths.contact(id))
                    }
                },
            )
        }
        page(Paths.THREAD, text("conversationId"), text("threadRootId"), maybe("at"), wide = true) {
            ConversationScreen(onBack = back, onOpenThread = { _, _ -> }, onOpenInfo = { _, _ -> })
        }
        page(Paths.SERVER_PAGE, text("serverId"), text("page"), maybe("item")) { e ->
            val id = e.text("serverId").orEmpty()
            ServerSettingsScreen(
                page = ServerPage.valueOf(e.text("page") ?: ServerPage.ROOT.name),
                item = e.text("item"),
                onBack = back,
                onOpen = { page, item -> nav.navigate(Paths.server(id, page, item)) },
                onGone = { nav.popBackStack(Paths.NOTHING, inclusive = false); around.showServer("") },
                onOpenMessage = { conv, root, at -> nav.navigate(if (root != null) Paths.thread(conv, root, at) else Paths.conversation(conv, at)) },
            )
        }
        page(Paths.FORUM, text("conversationId")) { e ->
            val conv = e.text("conversationId").orEmpty()
            ForumScreen(onBack = back, onOpenPost = { nav.navigate(Paths.thread(conv, it)) }, onOpenServer = { Paths.serverOf(conv)?.let(around.showServer) })
        }
        page(Paths.CREATE_SERVER) { CreateServerScreen(onBack = back, onCreated = { nav.popBackStack(Paths.NOTHING, inclusive = false); around.showServer(it) }) }
        page(Paths.JOIN_SERVER) { JoinServerScreen(onBack = back, onDone = back, onOpen = { nav.popBackStack(Paths.NOTHING, inclusive = false); around.showServer(it) }) }
        page(Paths.CONTACT, text("contactId")) {
            ContactDetailScreen(onBack = back, onCall = { id, video -> around.call("dm:$id", video) }, onOpenConversation = { nav.show(Paths.conversation(it)) })
        }
        page(Paths.GROUP, text("groupId")) {
            GroupInfoScreen(
                onBack = back,
                onAddPeople = { nav.navigate(Paths.pick(PickMode.ADD_TO_GROUP, it)) },
                onOpenContact = { nav.navigate(Paths.contact(it)) },
                onLeft = { nav.popBackStack(Paths.NOTHING, inclusive = false) },
                onShowMessage = around.say,
            )
        }
        page(Paths.ADD_CONTACT) { AddContactScreen(onBack = back, onSent = back) }
        page(Paths.MY_CODE) { MyCodeScreen(onBack = back) }
        page(Paths.PICK, text("mode"), maybe("groupId")) { e ->
            val mode = PickMode.valueOf(e.text("mode") ?: PickMode.DIRECT.name)
            PickContactsScreen(
                mode = mode, onBack = back,
                onDone = { id ->
                    when (mode) {
                        PickMode.ADD_TO_GROUP -> nav.back()
                        PickMode.CALL -> { nav.back(); around.call(id, false) }
                        else -> nav.show(Paths.conversation(id))
                    }
                },
                onAddContact = { nav.navigate(Paths.ADD_CONTACT) },
            )
        }
        page(Paths.SETTINGS, text("page")) { e ->
            SettingsScreen(
                page = SettingsPage.valueOf(e.text("page") ?: SettingsPage.ROOT.name),
                onBack = back,
                onOpen = { nav.navigate(Paths.settings(it)) },
                onPreviewIntro = around.previewIntro,
                onWiped = around.erased,
            )
        }
    }
}

/** No chat is open: almost nothing, and the few keys worth knowing. */
@Composable
private fun Nothing() {
    val c = Fetch.colors
    Box(Modifier.fillMaxSize().scenery(), contentAlignment = Alignment.Center) { Column(Modifier.plate(gap = false).padding(horizontal = 22.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(44.dp, 40.dp)) { bubble(c.strokeStrong, 0f, 0f, size.width) }
        Spacer(Modifier.height(22.dp))
        // Two columns, as wide as their words: letters may be a third larger.
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Ctrl K", "Ctrl B", "Ctrl Shift B").forEach { Text(it, style = Fetch.type.meta, color = c.textSecondary) } }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { listOf("search", "hide the list", "hide the details").forEach { Text(it, style = Fetch.type.meta, color = c.textMuted) } }
        }
    } }
}
