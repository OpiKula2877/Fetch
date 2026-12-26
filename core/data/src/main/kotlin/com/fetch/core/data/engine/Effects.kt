package com.fetch.core.data.engine

import com.fetch.core.common.Markup
import com.fetch.core.database.MessageEntity
import com.fetch.core.model.MessageKind
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Retired
import com.fetch.core.protocol.WireJson
import com.fetch.core.protocol.fx

internal fun kindOf(m: Body.Media): MessageKind = when {
    m.fx is Fx.File || m.fx == Fx.Round -> MessageKind.FILE
    m.mime.startsWith("audio") -> MessageKind.VOICE
    m.mime.startsWith("image") -> MessageKind.IMAGE
    else -> MessageKind.FILE
}

/** Files what [body] does next to what it says. */
internal fun MessageEntity.effects(body: Body?): MessageEntity {
    val base = copy(forwarded = (body as? Body.Text)?.forwarded ?: (body as? Body.Media)?.forwarded ?: false, fxRef = (body as? Body.Media)?.root)
    (body as? Body.Text)?.let { Retired.of(it.fxw) }?.let { return base.retired(it) }
    val f = body?.fx ?: return base
    // The bytes of a picture or sound are in a file already.
    val slim = if (body is Body.Media) body.copy(inline = null, waveform = null) else body
    return base.copy(
        fx = (body as? Body.Text)?.fxw?.kind ?: (body as? Body.Media)?.fxw?.kind,
        extraJson = WireJson.encodeToString(Body.serializer(), slim),
        fxAt = (f as? Fx.Event)?.at,
        fxRef = when (f) { is Fx.Move -> f.game; is Fx.File -> f.hash; else -> base.fxRef },
    )
}

/** Only the words of a kind that is no more. What its writer wanted gone still goes. */
private fun MessageEntity.retired(w: Retired.Was) = copy(
    body = w.text?.take(MessagingEngine.MAX_TEXT) ?: body, fx = null, fxAt = null,
    expiresIn = if (w.until != null) 0 else if (w.seconds > 0 && !mine) w.seconds else expiresIn, expiresAt = w.until ?: expiresAt,
)

/** The same for a message that is in a chat since an older version. */
internal fun MessageEntity.modern(now: Long): MessageEntity {
    val was = extraJson?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it) }.getOrNull() } as? Body.Text
    // Ours that everybody has read: its words are gone for good.
    val w = Retired.of(was?.fxw) ?: return copy(fx = null, fxAt = null, extraJson = null, deleted = deleted || extraJson == null && fx == "burn")
    val m = retired(w).copy(extraJson = extraJson.takeIf { was?.title != null })
    // Seen but never opened: a day to read it.
    return if (w.seconds > 0 && !mine) m.copy(expiresAt = expiresAt ?: readAt?.let { now + 86_400_000 }) else m.copy(expiresAt = expiresAt)
}

internal val MessageEntity.effect: Fx?
    get() = if (fx == null) null else extraJson?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it).fx }.getOrNull() }

/** Takes no effect along that belongs to its chat, its moment or its reader. */
internal fun forwardable(m: MessageEntity): Boolean =
    !m.deleted && m.kind != MessageKind.SYSTEM.name && m.kind != MessageKind.POLL.name &&
        m.fx !in setOf(Fx.SEALED, Fx.GAME, Fx.MOVE)

/** One line about a message, for lists, replies and notifications. */
fun previewOf(kind: String?, body: String?, fx: String?, deleted: Boolean = false, pack: Boolean = false): String? = when {
    kind == null -> null
    deleted -> "Message deleted"
    fx == Fx.STICKER -> "Sticker"
    fx == Fx.CLIP -> "Sound"
    fx == Fx.ROUND -> "Video message"
    fx == Fx.FILE -> "File · $body"
    fx == Fx.THEME -> "A look to try on"
    kind == MessageKind.VOICE.name -> "Voice message"
    kind == MessageKind.IMAGE.name -> (if (pack) "Photos" else "Photo").let { if (body.isNullOrBlank()) it else "$it · $body" }
    kind == MessageKind.FILE.name -> "File"
    kind == MessageKind.STICKER.name -> "Sticker"
    kind == MessageKind.POLL.name -> "Poll · $body"
    kind == MessageKind.TEXT.name -> body?.let(::plain)
    else -> body
}

internal val Body?.packed: Boolean get() = (this as? Body.Media)?.pack != null

/** Ten photos sent at once are one piece of news, not ten. */
internal class PackNews {
    private val told = LinkedHashSet<String>()

    /** Whether [body] only adds to photos we have spoken of already. Words under them are news again. */
    @Synchronized fun heard(body: Body?): Boolean {
        val m = body as? Body.Media ?: return false
        val first = told.add(m.pack ?: return false)
        if (told.size > 50) told.remove(told.first())
        return !first && m.caption.isBlank()
    }
}

/** Marked-up words without their marks; spoilers stay covered. */
fun plain(text: String): String = Markup.plain(text)
