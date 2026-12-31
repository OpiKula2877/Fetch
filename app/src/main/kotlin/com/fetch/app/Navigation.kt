package com.fetch.app

import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.fetch.core.data.Wanted
import com.fetch.feature.home.HomeTab
import com.fetch.feature.calls.CallsTab
import com.fetch.feature.calls.rememberCaller
import com.fetch.feature.contacts.AddContactScreen
import com.fetch.feature.contacts.ContactDetailScreen
import com.fetch.feature.contacts.ContactsTab
import com.fetch.feature.contacts.GroupInfoScreen
import com.fetch.feature.contacts.MyCodeScreen
import com.fetch.feature.contacts.PickContactsScreen
import com.fetch.feature.contacts.PickMode
import com.fetch.feature.conversation.ConversationScreen
import com.fetch.feature.home.HomeScreen
import com.fetch.feature.stories.StoriesRow
import com.fetch.feature.home.MenuTarget
import com.fetch.feature.onboarding.OnboardingRoute
import com.fetch.feature.servers.CreateServerScreen
import com.fetch.feature.servers.ForumScreen
import com.fetch.feature.servers.JoinServerScreen
import com.fetch.feature.servers.ServerPage
import com.fetch.feature.servers.ServerScreen
import com.fetch.feature.servers.ServerSettingsScreen
import com.fetch.feature.servers.ServersTab
import com.fetch.feature.settings.SettingsPage
import com.fetch.feature.settings.SettingsScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val CONVERSATION = "conversation/{conversationId}?at={at}"
    const val THREAD = "thread/{conversationId}/{threadRootId}?at={at}"
    const val CONTACT = "contact/{contactId}"
    const val GROUP = "group/{groupId}"
    const val ADD_CONTACT = "add-contact"
    const val MY_CODE = "my-code"
    const val PICK = "pick/{mode}?groupId={groupId}"
    const val SETTINGS = "settings/{page}"
    const val SERVER = "server/{serverId}"
    const val SERVER_PAGE = "server/{serverId}/{page}?item={item}"
    const val FORUM = "forum/{conversationId}"
    const val CREATE_SERVER = "create-server"
    const val JOIN_SERVER = "join-server"

    /** [at] is a message to open the chat at. */
    fun conversation(id: String, at: String? = null) = "conversation/${Uri.encode(id)}" + (at?.let { "?at=${Uri.encode(it)}" } ?: "")
    fun thread(id: String, root: String, at: String? = null) = "thread/${Uri.encode(id)}/${Uri.encode(root)}" + (at?.let { "?at=${Uri.encode(it)}" } ?: "")
    fun contact(id: String) = "contact/${Uri.encode(id)}"
    fun group(id: String) = "group/${Uri.encode(id)}"
    fun pick(mode: PickMode, groupId: String? = null) = "pick/${mode.name}" + (groupId?.let { "?groupId=${Uri.encode(it)}" } ?: "")
    fun server(id: String) = "server/${Uri.encode(id)}"
    fun server(id: String, page: ServerPage, item: String?) = "server/${Uri.encode(id)}/${page.name}" + (item?.let { "?item=${Uri.encode(it)}" } ?: "")
    fun forum(id: String) = "forum/${Uri.encode(id)}"

    /** A room's conversation id is `srv:<server>:<room>`. */
    fun serverOf(conversationId: String) = conversationId.takeIf { it.startsWith("srv:") }?.split(':')?.getOrNull(1)

    fun settings(page: SettingsPage) = "settings/${page.name}"
}

/** A chat to open, or a thread in it, at the message [at]. */
data class ChatGoal(val conversation: String, val thread: String? = null, val at: String? = null)

/** From a notification: above the chats, whatever was open. A screen of the same kind must not stay, since it would go on showing what it did. */
private fun NavHostController.land(route: String) = navigate(route) { popUpTo(Routes.HOME) }

private const val ANIM = 260
private val AT = navArgument("at") { type = NavType.StringType; nullable = true; defaultValue = null }

@Composable
fun FetchNavHost(
    hasIdentity: Boolean,
    pendingConversation: MutableStateFlow<ChatGoal?>,
    pendingServer: MutableStateFlow<String?>,
    pendingUpdate: MutableStateFlow<Boolean>,
    /** Somebody wants to become a contact. */
    pendingRequests: MutableStateFlow<Boolean>,
    /** The stories above the chats take it from there. */
    pendingStory: StateFlow<Wanted?>,
    isForum: suspend (conversationId: String) -> Boolean,
    onIdentityReady: () -> Unit,
    onRestart: () -> Unit,
    onPreviewIntro: () -> Unit,
    onOpenCall: () -> Unit,
    onUpdate: () -> Unit,
    nav: NavHostController = rememberNavController(),
) {
    LaunchedEffect(hasIdentity) {
        if (!hasIdentity) return@LaunchedEffect
        pendingConversation.collect { to ->
            if (to != null) {
                pendingConversation.value = null
                val open = nav.currentBackStackEntry?.arguments
                val there = to.at == null && open?.getString("conversationId") == to.conversation && open.getString("threadRootId") == to.thread
                if (!there) nav.land(
                    if (to.thread != null) Routes.thread(to.conversation, to.thread, to.at)
                    else if (isForum(to.conversation)) Routes.forum(to.conversation) else Routes.conversation(to.conversation, to.at),
                )
            }
        }
    }
    LaunchedEffect(hasIdentity) {
        if (!hasIdentity) return@LaunchedEffect
        pendingServer.collect { id ->
            if (id != null) {
                pendingServer.value = null
                val open = nav.currentBackStackEntry
                if (open?.destination?.route != Routes.SERVER || open.arguments?.getString("serverId") != id) nav.land(Routes.server(id))
            }
        }
    }
    LaunchedEffect(hasIdentity) {
        if (!hasIdentity) return@LaunchedEffect
        pendingUpdate.collect { asked ->
            if (asked) {
                pendingUpdate.value = false
                // The card above the chats shows how it goes.
                nav.popBackStack(Routes.HOME, inclusive = false)
                onUpdate()
            }
        }
    }
    LaunchedEffect(hasIdentity) { if (hasIdentity) pendingRequests.collect { if (it) nav.popBackStack(Routes.HOME, inclusive = false) } }
    LaunchedEffect(hasIdentity) { if (hasIdentity) pendingStory.collect { if (it != null) nav.popBackStack(Routes.HOME, inclusive = false) } }
    // Taps that land while a screen is already sliding away must not close the one below it, let alone the last one.
    fun back() {
        val settled = nav.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED
        if (settled && nav.previousBackStackEntry != null) nav.popBackStack()
    }
    // From a room's header, go back to the server if we came from it.
    fun openServer(id: String) {
        val under = nav.previousBackStackEntry
        if (under?.destination?.route == Routes.SERVER && under.arguments?.getString("serverId") == id) nav.popBackStack()
        else nav.navigate(Routes.server(id))
    }
    val context = LocalContext.current
    val call = rememberCaller(onStarted = onOpenCall, onProblem = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() })
    // Fixed at first composition: creating an identity mid-onboarding must not swap the graph under the user.
    val start = androidx.compose.runtime.remember { if (hasIdentity) Routes.HOME else Routes.ONBOARDING }
    NavHost(
        navController = nav,
        startDestination = start,
        enterTransition = { slideInHorizontally(tween(ANIM, easing = FastOutSlowInEasing)) { it / 6 } + fadeIn(tween(ANIM)) },
        exitTransition = { fadeOut(tween(ANIM / 2)) },
        popEnterTransition = { fadeIn(tween(ANIM)) },
        popExitTransition = { slideOutHorizontally(tween(ANIM, easing = FastOutSlowInEasing)) { it / 6 } + fadeOut(tween(ANIM / 2)) },
    ) {
        composable(Routes.ONBOARDING) {
            OnboardingRoute(
                onDone = {
                    onIdentityReady()
                    nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                },
                onRestored = onRestart,
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                onOpenConversation = { nav.navigate(Routes.conversation(it)) },
                onOpenFound = { f ->
                    val root = f.threadRootId
                    nav.navigate(if (root != null) Routes.thread(f.conversationId, root, f.id) else Routes.conversation(f.conversationId, f.id))
                },
                onNewMessage = { nav.navigate(Routes.pick(PickMode.DIRECT)) },
                onNewGroup = { nav.navigate(Routes.pick(PickMode.GROUP)) },
                onAddContact = { nav.navigate(Routes.ADD_CONTACT) },
                onMenu = { target ->
                    nav.navigate(
                        when (target) {
                            MenuTarget.PROFILE -> Routes.settings(SettingsPage.PROFILE)
                            MenuTarget.SAVED -> Routes.HOME // the home screen opens it itself
                            MenuTarget.SHARE_CODE -> Routes.MY_CODE
                            MenuTarget.SETTINGS -> Routes.settings(SettingsPage.ROOT)
                            MenuTarget.PRIVACY -> Routes.settings(SettingsPage.PRIVACY)
                            MenuTarget.APPEARANCE -> Routes.settings(SettingsPage.APPEARANCE)
                            MenuTarget.RELAYS -> Routes.settings(SettingsPage.NETWORK)
                            MenuTarget.ABOUT -> Routes.settings(SettingsPage.ABOUT)
                        },
                    )
                },
                stories = { tall -> StoriesRow(onOpenConversation = { nav.navigate(Routes.conversation(it)) }, tall) },
                goTo = if (pendingStory.collectAsStateWithLifecycle().value != null) HomeTab.MESSAGES else if (pendingRequests.collectAsStateWithLifecycle().value) HomeTab.CONTACTS else null,
                onThere = { pendingRequests.value = false },
                serversTab = { show ->
                    ServersTab(
                        onOpen = { nav.navigate(Routes.server(it)) },
                        onCreate = { nav.navigate(Routes.CREATE_SERVER) },
                        onJoin = { nav.navigate(Routes.JOIN_SERVER) },
                        onShowMessage = show,
                    )
                },
                callsTab = {
                    CallsTab(
                        onCall = call,
                        onOpenConversation = { nav.navigate(Routes.conversation(it)) },
                        onNewCall = { nav.navigate(Routes.pick(PickMode.CALL)) },
                    )
                },
                contactsTab = { padding, show ->
                    ContactsTab(
                        onOpenContact = { nav.navigate(Routes.contact(it)) },
                        onAdd = { nav.navigate(Routes.ADD_CONTACT) },
                        onShowMessage = show,
                        contentPadding = padding,
                    )
                },
            )
        }
        composable(Routes.CONVERSATION, arguments = listOf(navArgument("conversationId") { type = NavType.StringType }, AT)) {
            ConversationScreen(
                onBack = ::back,
                onCall = call,
                onOpenThread = { conv, root -> nav.navigate(Routes.thread(conv, root)) },
                onOpenInfo = { isGroup, id -> if (Routes.serverOf(id) != null) openServer(Routes.serverOf(id)!!) else if (id.isNotEmpty()) nav.navigate(if (isGroup) Routes.group(id) else Routes.contact(id)) },
            )
        }
        composable(
            Routes.THREAD,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType }, navArgument("threadRootId") { type = NavType.StringType }, AT),
        ) {
            ConversationScreen(
                onBack = ::back,
                onOpenThread = { _, _ -> },
                onOpenInfo = { _, _ -> },
            )
        }
        composable(Routes.SERVER, arguments = listOf(navArgument("serverId") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("serverId").orEmpty()
            ServerScreen(
                onBack = ::back,
                onOpenRoom = { conv, forum -> nav.navigate(if (forum) Routes.forum(conv) else Routes.conversation(conv)) },
                onOpenPage = { page, item -> nav.navigate(Routes.server(id, page, item)) },
                onVoice = { call(it, false) },
                onJoin = { nav.navigate(Routes.JOIN_SERVER) },
            )
        }
        composable(
            Routes.SERVER_PAGE,
            arguments = listOf(
                navArgument("serverId") { type = NavType.StringType },
                navArgument("page") { type = NavType.StringType },
                navArgument("item") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val id = entry.arguments?.getString("serverId").orEmpty()
            ServerSettingsScreen(
                page = ServerPage.valueOf(entry.arguments?.getString("page") ?: ServerPage.ROOT.name),
                item = entry.arguments?.getString("item"),
                onBack = ::back,
                onOpen = { page, item -> nav.navigate(Routes.server(id, page, item)) },
                onGone = { nav.popBackStack(Routes.HOME, inclusive = false) },
                onOpenMessage = { conv, root, at -> nav.navigate(if (root != null) Routes.thread(conv, root, at) else Routes.conversation(conv, at)) },
            )
        }
        composable(Routes.FORUM, arguments = listOf(navArgument("conversationId") { type = NavType.StringType })) { entry ->
            val conv = entry.arguments?.getString("conversationId").orEmpty()
            ForumScreen(
                onBack = ::back,
                onOpenPost = { nav.navigate(Routes.thread(conv, it)) },
                onOpenServer = { Routes.serverOf(conv)?.let(::openServer) },
            )
        }
        composable(Routes.CREATE_SERVER) {
            CreateServerScreen(
                onBack = ::back,
                onCreated = { nav.navigate(Routes.server(it)) { popUpTo(Routes.HOME) } },
            )
        }
        composable(Routes.JOIN_SERVER) {
            JoinServerScreen(onBack = ::back, onDone = { nav.popBackStack() }, onOpen = { nav.navigate(Routes.server(it)) { popUpTo(Routes.HOME) } })
        }
        composable(Routes.CONTACT, arguments = listOf(navArgument("contactId") { type = NavType.StringType })) {
            ContactDetailScreen(
                onBack = ::back,
                onCall = { id, video -> call("dm:$id", video) },
                onOpenConversation = { id ->
                    // From a chat's header, go back to it instead of stacking a second copy.
                    if (!nav.popBackStack(Routes.CONVERSATION, inclusive = false)) nav.navigate(Routes.conversation(id))
                },
            )
        }
        composable(Routes.GROUP, arguments = listOf(navArgument("groupId") { type = NavType.StringType })) {
            GroupInfoScreen(
                onBack = ::back,
                onAddPeople = { nav.navigate(Routes.pick(PickMode.ADD_TO_GROUP, it)) },
                onOpenContact = { nav.navigate(Routes.contact(it)) },
                onLeft = { nav.popBackStack(Routes.HOME, inclusive = false) },
                onShowMessage = {},
            )
        }
        composable(Routes.ADD_CONTACT) {
            AddContactScreen(onBack = ::back, onSent = { nav.popBackStack() })
        }
        composable(Routes.MY_CODE) {
            MyCodeScreen(onBack = ::back)
        }
        composable(
            Routes.PICK,
            arguments = listOf(
                navArgument("mode") { type = NavType.StringType },
                navArgument("groupId") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val mode = PickMode.valueOf(entry.arguments?.getString("mode") ?: PickMode.DIRECT.name)
            PickContactsScreen(
                mode = mode,
                onBack = ::back,
                onDone = { id ->
                    if (mode == PickMode.ADD_TO_GROUP) {
                        nav.popBackStack()
                    } else if (mode == PickMode.CALL) {
                        nav.popBackStack()
                        call(id, false)
                    } else {
                        nav.navigate(Routes.conversation(id)) { popUpTo(Routes.HOME) }
                    }
                },
                onAddContact = { nav.navigate(Routes.ADD_CONTACT) },
            )
        }
        composable(Routes.SETTINGS, arguments = listOf(navArgument("page") { type = NavType.StringType })) { entry ->
            val page = SettingsPage.valueOf(entry.arguments?.getString("page") ?: SettingsPage.ROOT.name)
            SettingsScreen(
                page = page,
                onBack = ::back,
                onOpen = { nav.navigate(Routes.settings(it)) },
                onPreviewIntro = onPreviewIntro,
                onWiped = onRestart,
            )
        }
    }
}
