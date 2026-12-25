package com.fetch.core.model

/**
 * A published version of Fetch. [sha256] is what the site says the file must hash to, [proof] where its signature is.
 * Apps for Android carry their signature inside.
 */
data class Release(val version: String, val url: String, val size: Long, val sha256: String, val proof: String = "")

/** Where an update of the app stands. */
sealed interface UpdateState {
    /** Not asked yet, or nothing newer was found at [checked]. */
    data class Current(val checked: Long = 0) : UpdateState
    data object Checking : UpdateState
    /** Loaded, checked and lying here. Only now somebody is asked. */
    data class Ready(val release: Release) : UpdateState
    /** On its way, without a word about it. */
    data class Loading(val release: Release, val done: Float) : UpdateState
    /** Checked and handed to the system. [asks]: it wants a yes from the person first. */
    data class Installing(val release: Release, val asks: Boolean = false) : UpdateState
    /** [silent]: it went wrong while nobody had asked for anything, and will be tried again. */
    data class Failed(val why: String, val release: Release?, val silent: Boolean = false) : UpdateState
}
