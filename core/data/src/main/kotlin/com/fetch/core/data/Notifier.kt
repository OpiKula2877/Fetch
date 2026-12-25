package com.fetch.core.data

/** Implemented by the app module, which knows how to build intents into its activities. */
interface Notifier {
    fun message(conversationId: String, title: String, text: String, avatar: ByteArray?)
    fun contactRequest(contactId: String, name: String)
    /** Someone used an invite and waits to be let in. */
    fun joinRequest(serverId: String, serverName: String, name: String)
    fun serverNews(serverId: String, title: String, text: String)
    /** A comment or a heart, or that the run of daily photos is about to end. [id]: a story, or MessagingEngine.MOMENTS. */
    fun story(id: String, title: String, text: String)
    fun cancel(conversationId: String)
    /** The server's own screen is open, so its requests and news have been seen. */
    fun cancelServer(serverId: String)
}
