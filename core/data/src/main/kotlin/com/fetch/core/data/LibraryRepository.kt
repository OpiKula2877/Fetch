package com.fetch.core.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.fetch.core.common.Synth
import com.fetch.core.common.SystemClock
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.database.ClipEntity
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.MessageDao
import com.fetch.core.database.StickerEntity
import com.fetch.core.data.engine.effect
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.Fx
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Stickers and sounds kept on this phone. They can be used in any chat and travel along in a backup. */
@Singleton
class LibraryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    db: FetchDatabase,
    private val messages: MessageDao,
    private val media: MediaRepository,
    private val line: PhoneLine,
) {
    private val dao = db.library()

    val stickers: Flow<List<StickerEntity>> = dao.observeStickers()
    /** The app's own sounds are made the first time somebody looks. */
    val clips: Flow<List<ClipEntity>> = flow { coroutineScope { launch(Dispatchers.IO) { runCatching { makeOwn() } }; emitAll(dao.observeClips()) } }

    /** False if the same sticker is here already. */
    suspend fun keepSticker(name: String, data: ByteArray, sheet: ByteArray?, source: String, origin: String? = null): Boolean {
        val id = sha256(if (sheet == null) data else data + sheet).toHex()
        line.phone?.tell(Act.KeepSticker(name, data, sheet, source, origin))
        return dao.keepSticker(StickerEntity(id, name.trim().take(24).ifEmpty { "sticker" }, data, sheet, source, origin, addedAt = SystemClock.now())) != -1L
    }

    /** Keeps a sticker somebody sent. */
    suspend fun keepSticker(messageId: String, from: String): Boolean {
        val m = messages.get(messageId)
        val f = m?.effect as? Fx.Sticker ?: throw FetchMediaException("That isn't a sticker")
        val file = media.fetch(messageId) ?: throw FetchMediaException("That sticker isn't here any more")
        return keepSticker(f.name, file.readBytes(), f.sheet, if (m.mine) MINE else OTHERS, from)
    }

    suspend fun setFavourite(id: String, on: Boolean) { dao.setFavourite(id, on); line.phone?.tell(Act.Favourite(id, on)) }
    suspend fun dropSticker(id: String) { dao.dropSticker(id); line.phone?.tell(Act.DropSticker(id)) }
    suspend fun usedSticker(id: String) { dao.used(id, SystemClock.now()); line.phone?.tell(Act.UsedSticker(id)) }

    suspend fun sendSticker(conversationId: String, s: StickerEntity, size: Int, width: Int, height: Int, replyTo: String?, threadRoot: String?) {
        media.sendSmall(
            conversationId, "image/webp", s.data, Fx.Sticker(s.name, size.coerceIn(Fx.MIN_STICKER, Fx.MAX_STICKER), s.sheet), width, height, replyTo = replyTo, threadRoot = threadRoot,
        )
        usedSticker(s.id)
    }

    private val making = Mutex()

    /** On a linked computer they come from the phone. */
    suspend fun makeOwn(): Unit = if (line.phone != null) Unit else making.withLock {
        val have = dao.observeClips().first().filter { it.source == BUILT_IN }.map { it.name }.toSet()
        Synth.board.filterKeys { it !in have }.forEach { (name, make) -> keepSound(name, make(), Synth.RATE, BUILT_IN) }
    }

    suspend fun clip(id: String): ClipEntity? = dao.clip(id)

    /** A sound file as its name and samples, at most a minute of it. */
    suspend fun readSound(uri: Uri): Triple<String, ShortArray, Int> = withContext(Dispatchers.IO) {
        val pcm = AudioFiles.decode(context, uri, 60_000)
        if (pcm.durationMs < 100) throw FetchMediaException("There is no sound in that file")
        val file = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
        Triple(file?.substringBeforeLast('.').orEmpty(), pcm.samples, pcm.rate)
    }

    suspend fun keepSound(name: String, samples: ShortArray, rate: Int, source: String = MINE): ClipEntity = withContext(Dispatchers.IO) {
        // Every sound has to fit into one message. The longest ones give up their highest tones for that.
        val long = samples.size * 1000L / rate > 3_000 && rate >= 44_100
        val pcm = if (long) Pcm(ShortArray(samples.size / 2) { ((samples[it * 2] + samples[it * 2 + 1]) / 2).toShort() }, rate / 2) else Pcm(samples, rate)
        val bits = (MediaRepository.INLINE_LIMIT * 0.86 * 8_000 / pcm.durationMs.coerceAtLeast(1)).toInt().coerceIn(24_000, 48_000)
        val file = File.createTempFile("clip", ".m4a", context.cacheDir)
        try {
            AudioFiles.encode(pcm, file, bits)
            if (file.length() > MediaRepository.INLINE_LIMIT) AudioFiles.encode(pcm, file, bits * 3 / 4)
            keepClip(name, "audio/mp4", file.readBytes(), pcm.durationMs, source)
        } finally { file.delete() }
    }

    private val decoded = object : LinkedHashMap<String, Pcm>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pcm>) = size > 12
    }

    /** A kept or received sound, ready to be played. Null if it isn't one. */
    suspend fun samples(data: ByteArray): Pcm? = withContext(Dispatchers.IO) {
        val id = sha256(data).toHex()
        synchronized(decoded) { decoded[id] }?.let { return@withContext it }
        val file = File.createTempFile("play", ".m4a", context.cacheDir)
        try {
            file.writeBytes(data)
            // Never more than a sound may have, whatever its sender put in.
            runCatching { AudioFiles.decode(file, 6_000) }.getOrNull()?.also { synchronized(decoded) { decoded[id] = it } }
        } finally { file.delete() }
    }

    suspend fun keepClip(name: String, mime: String, data: ByteArray, durationMs: Long, source: String): ClipEntity {
        val c = ClipEntity(sha256(data).toHex(), name.trim().take(24).ifEmpty { "sound" }, mime, data, durationMs, source, addedAt = SystemClock.now())
        dao.keepClip(c)
        line.phone?.tell(Act.KeepClip(name, mime, data, durationMs, source))
        return dao.clip(c.id) ?: c
    }

    suspend fun keepClip(messageId: String): ClipEntity {
        val m = messages.get(messageId)
        val f = m?.effect as? Fx.Clip ?: throw FetchMediaException("That isn't a sound")
        val file = media.fetch(messageId) ?: throw FetchMediaException("That sound isn't here any more")
        val a = com.fetch.core.data.engine.AttachmentCodec.decode(m.attachmentJson)
        // Everybody has these; only their files differ from phone to phone.
        dao.observeClips().first().firstOrNull { it.source == BUILT_IN && it.name == f.name && it.durationMs == a?.durationMs }?.let { return it }
        return keepClip(f.name, a?.mime ?: "audio/mp4", file.readBytes(), a?.durationMs ?: 0, if (m.mine) MINE else OTHERS)
    }

    suspend fun renameClip(id: String, name: String) { dao.renameClip(id, name.trim().take(24)); line.phone?.tell(Act.RenameClip(id, name)) }
    suspend fun dropClip(id: String) { dao.dropClip(id); line.phone?.tell(Act.DropClip(id)) }

    suspend fun sendClip(conversationId: String, c: ClipEntity, replyTo: String? = null, threadRoot: String? = null) =
        media.sendSmall(conversationId, c.mime, c.data, Fx.Clip(c.name), durationMs = c.durationMs, replyTo = replyTo, threadRoot = threadRoot)

    companion object {
        const val MINE = "MINE"
        const val OTHERS = "OTHERS"
        const val SERVER = "SERVER"
        const val BUILT_IN = "BUILT_IN"
    }
}
