package com.fetch.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** What another app wants to send with Fetch. [to] is the chat, if somebody was picked in Android's own list. */
internal class Given(val uris: List<Uri>, val type: String?, val text: String, val to: String?)

internal val Intent.shares: Boolean get() = action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE

/**
 * Reads what was shared. Null if it was shared once before: the list of recent apps starts Fetch with its last intent again.
 * Any app can send us this, so nothing in it is taken for granted.
 */
internal fun Context.given(intent: Intent): Given? {
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    return runCatching {
        val named = if (intent.action == Intent.ACTION_SEND_MULTIPLE) IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        val clip = intent.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } }.orEmpty()
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        Given(named.ifEmpty { clip }.filter(::foreign), intent.type, text, intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID))
    }.getOrElse { Given(emptyList(), null, "", null) }
}

/**
 * Whether it comes from another app. We can read our own files, so an app that knew where one is could otherwise have
 * somebody send it: by its path, or through our own provider.
 */
private fun Context.foreign(uri: Uri): Boolean {
    if (uri.scheme != "content") return false
    val from = uri.authority?.substringAfterLast('@') ?: return false
    return packageManager.resolveContentProvider(from, 0)?.packageName != packageName
}
