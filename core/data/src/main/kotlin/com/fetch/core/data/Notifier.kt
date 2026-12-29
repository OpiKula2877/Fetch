package com.fetch.core.data

/** Implemented by the app module, which knows how to build intents into its activities. */
interface Notifier {
    /** [thread]: the message it was written under, if it belongs to a thread. */
    fun message(conversationId: String, title: String, text: String, avatar: ByteArray?, thread: String? = null)
    fun contactRequest(contactId: String, name: String)
    /** Someone used an invite and waits to be let in. */
    fun joinRequest(serverId: String, serverName: String, name: String)
    fun serverNews(serverId: String, title: String, text: String)
    /** A comment, or a heart if [heart], or that the run of daily photos is about to end. [id]: a story or photo of the day, or MessagingEngine.MOMENTS. */
    fun story(id: String, title: String, text: String, heart: Boolean = false)
    /** The comments under it have been read, or with [hearts] who gave it a heart. */
    fun cancelStory(id: String, hearts: Boolean)
    /** The chat has been read, or the contact request with this id. */
    fun cancel(conversationId: String)
    /** The server's own screen is open, so its requests and news have been seen. */
    fun cancelServer(serverId: String)
}
