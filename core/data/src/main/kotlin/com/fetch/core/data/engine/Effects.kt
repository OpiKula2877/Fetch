package com.fetch.core.data.engine

import com.fetch.core.common.Markup
import com.fetch.core.database.MessageEntity
import com.fetch.core.model.MessageKind
import com.fetch.core.protocol.Blasts
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.WireJson
import com.fetch.core.protocol.fx

/** Time a blown up or burnt message stays, so its end can be seen. */
internal const val AFTERGLOW = 1_600L

internal fun kindOf(m: Body.Media): MessageKind = when {
    m.fx is Fx.File || m.fx == Fx.Round -> MessageKind.FILE
    m.mime.startsWith("audio") -> MessageKind.VOICE
    m.mime.startsWith("image") -> MessageKind.IMAGE
    else -> MessageKind.FILE
}

/** Files what [body] does next to what it says. An effect its sender has no right to is left out: the words stay. */
internal inline fun MessageEntity.effects(body: Body?, may: (Fx) -> Boolean = { true }): MessageEntity {
    val base = copy(forwarded = (body as? Body.Text)?.forwarded ?: (body as? Body.Media)?.forwarded ?: false, fxRef = (body as? Body.Media)?.root)
    val f = body?.fx?.takeIf(may) ?: return base
    if (f is Fx.Nuke && !Blasts.plausible(f.at, createdAt)) return base
    // The bytes of a picture or sound are in a file already.
    val slim = if (body is Body.Media) body.copy(inline = null, waveform = null) else body
    return base.copy(
        fx = (body as? Body.Text)?.fxw?.kind ?: (body as? Body.Media)?.fxw?.kind,
        extraJson = WireJson.encodeToString(Body.serializer(), slim),
        fxAt = when (f) { is Fx.Nuke -> f.at; is Fx.Bomb -> f.at; is Fx.Capsule -> f.at; is Fx.Event -> f.at; else -> null },
        fxRef = when (f) { is Fx.Move -> f.game; is Fx.File -> f.hash; else -> base.fxRef },
        // These keep their own time. A chat's disappearing timer would take a blast, or a fuse, away too early.
        expiresIn = if (f is Fx.Bomb || f is Fx.Burn || f is Fx.Nuke || f is Fx.Sweep) 0 else expiresIn,
        expiresAt = when (f) { is Fx.Bomb -> f.at + AFTERGLOW; is Fx.Burn, is Fx.Nuke, is Fx.Sweep -> null; else -> expiresAt },
    )
}

internal val MessageEntity.effect: Fx?
    get() = if (fx == null) null else extraJson?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it).fx }.getOrNull() }

/** Takes no effect along that belongs to its chat, its moment or its reader. */
internal fun forwardable(m: MessageEntity): Boolean =
    !m.deleted && m.kind != MessageKind.SYSTEM.name && m.kind != MessageKind.POLL.name &&
        m.fx !in setOf(Fx.SEALED, Fx.BOMB, Fx.CAPSULE, Fx.BURN, Fx.INK, Fx.NUKE, Fx.SWEEP, Fx.GAME, Fx.MOVE)

/** One line about a message, for lists, replies and notifications. */
fun previewOf(kind: String?, body: String?, fx: String?, deleted: Boolean = false): String? = when {
    kind == null -> null
    fx == Fx.BURN && deleted -> "Burned"
    deleted -> "Message deleted"
    fx == Fx.INK -> "Invisible ink"
    fx == Fx.STICKER -> "Sticker"
    fx == Fx.CLIP -> "Sound"
    fx == Fx.ROUND -> "Video message"
    fx == Fx.FILE -> "File · $body"
    fx == Fx.THEME -> "A look to try on"
    kind == MessageKind.VOICE.name -> "Voice message"
    kind == MessageKind.IMAGE.name -> if (body.isNullOrBlank()) "Photo" else "Photo · $body"
    kind == MessageKind.FILE.name -> "File"
    kind == MessageKind.STICKER.name -> "Sticker"
    kind == MessageKind.POLL.name -> "Poll · $body"
    kind == MessageKind.TEXT.name -> body?.let(::plain)
    else -> body
}

/** Marked-up words without their marks; spoilers stay covered. */
fun plain(text: String): String = Markup.plain(text)
