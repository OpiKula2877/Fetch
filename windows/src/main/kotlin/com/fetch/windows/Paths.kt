package com.fetch.windows

import android.net.Uri
import com.fetch.feature.contacts.PickMode
import com.fetch.feature.servers.ServerPage
import com.fetch.feature.settings.SettingsPage

/** Addresses of everything that opens in the middle of the window. */
object Paths {
    const val NOTHING = "nothing"
    const val CONVERSATION = "conversation/{conversationId}?at={at}"
    const val THREAD = "thread/{conversationId}/{threadRootId}?at={at}"
    const val CONTACT = "contact/{contactId}"
    const val GROUP = "group/{groupId}"
    const val ADD_CONTACT = "add-contact"
    const val MY_CODE = "my-code"
    const val PICK = "pick/{mode}?groupId={groupId}"
    const val SETTINGS = "settings/{page}"
    const val SERVER_PAGE = "server/{serverId}/{page}?item={item}"
    const val FORUM = "forum/{conversationId}"
    const val CREATE_SERVER = "create-server"
    const val JOIN_SERVER = "join-server"

    fun conversation(id: String, at: String? = null) = "conversation/${Uri.encode(id)}" + (at?.let { "?at=${Uri.encode(it)}" } ?: "")
    fun thread(id: String, root: String, at: String? = null) = "thread/${Uri.encode(id)}/${Uri.encode(root)}" + (at?.let { "?at=${Uri.encode(it)}" } ?: "")
    fun contact(id: String) = "contact/${Uri.encode(id)}"
    fun group(id: String) = "group/${Uri.encode(id)}"
    fun pick(mode: PickMode, groupId: String? = null) = "pick/${mode.name}" + (groupId?.let { "?groupId=${Uri.encode(it)}" } ?: "")
    fun server(id: String, page: ServerPage, item: String?) = "server/${Uri.encode(id)}/${page.name}" + (item?.let { "?item=${Uri.encode(it)}" } ?: "")
    fun forum(id: String) = "forum/${Uri.encode(id)}"
    fun settings(page: SettingsPage) = "settings/${page.name}"

    /** A room's conversation id is `srv:<server>:<room>`. */
    fun serverOf(conversationId: String) = conversationId.takeIf { it.startsWith("srv:") }?.split(':')?.getOrNull(1)
}

/** Where a notification leads. */
sealed interface Goal {
    /** [thread]: the message its thread is under. [at]: the message to open it at. */
    data class Chat(val id: String, val thread: String? = null, val at: String? = null) : Goal
    data class Server(val id: String) : Goal
    data object Contacts : Goal
    data object Update : Goal
    /** As in [com.fetch.core.data.Wanted]. */
    data class Story(val id: String, val hearts: Boolean = false) : Goal
}
