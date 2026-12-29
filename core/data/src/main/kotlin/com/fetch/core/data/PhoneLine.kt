package com.fetch.core.data

import com.fetch.core.protocol.Act
import com.fetch.core.data.engine.FetchException
import com.fetch.core.protocol.LinkMsg
import com.fetch.core.protocol.Versions
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On a computer that shows somebody's phone: that phone. The classes the screens use hand it whatever changes
 * something, and show at once what can be shown at once.
 */
interface Phone {
    /** Has it done now and waits until our copy shows it. Throws what went wrong, also when the phone isn't there. */
    suspend fun ask(act: Act): String
    /** Has it done as soon as the phone is there. [message]: the one it sends, to show there if it can't be sent. */
    suspend fun tell(act: Act, message: String? = null)
    /** For the moment only: lost if the phone isn't there. */
    fun say(m: LinkMsg)
    /** Something that lies in a file on the phone. Null if it isn't there or the phone isn't. */
    suspend fun load(kind: String, id: String): ByteArray?
    /** Somebody has Fetch open here, so contacts may see them online. */
    fun active(on: Boolean)
    /** The version of Fetch on the phone. Empty until it has said so. */
    val version: String
    /** Members seen lately, by server. */
    val online: Flow<Map<String, Set<String>>>
}

/** An older phone would pass over what it doesn't know, without a word. */
fun Phone.needs(since: String) {
    if (version.isEmpty() || Versions.newer(since, version)) throw FetchException("Update Fetch on your phone first")
}

/** Where a linked computer and its phone hook in. On an account of its own, and one without computers, both are empty. */
@Singleton
class PhoneLine @Inject constructor() {
    /** Set on a linked computer. */
    @Volatile var phone: Phone? = null
    /** Set on a phone with computers: hears of everything worth a notification, whatever this phone shows itself. */
    @Volatile var news: ((LinkMsg.News) -> Unit)? = null

    /** Says goodbye to the other devices before everything here is erased. */
    @Volatile var farewell: (suspend () -> Unit)? = null

    fun tell(kind: LinkMsg.News.Kind, id: String, title: String = "", text: String = "", thread: String? = null, story: String? = null, heart: Boolean = false) { news?.invoke(LinkMsg.News(kind, id, title, text, thread, story, heart)) }
}
