package com.fetch.core.model

/** A published version of Fetch. [sha256] is what the site says the file must hash to. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String, val notes: String = "")

/** Where an update of the app stands. */
sealed interface UpdateState {
    /** Not asked yet, or nothing newer was found at [checked]. */
    data class Current(val checked: Long = 0) : UpdateState
    data object Checking : UpdateState
    data class Ready(val release: Release) : UpdateState
    data class Loading(val release: Release, val done: Float) : UpdateState
    /** Checked and handed to Android. [asks]: it wants a yes from the person first. */
    data class Installing(val release: Release, val asks: Boolean = false) : UpdateState
    data class Failed(val why: String, val release: Release?) : UpdateState
}
