package com.fetch.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.fetch.core.common.takePlaceOf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.crypto.unb64
import com.fetch.core.data.engine.AttachmentCodec
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.database.ConversationDao
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.FileEntity
import com.fetch.core.database.MessageDao
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.nostr.Blossom
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.ChatLook
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Pieces
import com.fetch.core.protocol.WireJson
import com.fetch.core.protocol.wire
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Media: small blobs (voice notes) travel inline inside the encrypted message; larger ones
 * are encrypted on the phone and uploaded to a public Blossom server, which only ever sees
 * ciphertext. The decryption key travels inside the end-to-end encrypted message.
 */
@Singleton
class MediaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: MessagingEngine,
    private val messages: MessageDao,
    private val conversations: ConversationDao,
    private val settings: SettingsStore,
    private val db: FetchDatabase,
    private val line: PhoneLine,
) {
    private val http = OkHttpClient.Builder().callTimeout(120, TimeUnit.SECONDS).addInterceptor { chain ->
        // Only servers we chose ourselves are asked for the time. Downloads go wherever somebody's message says.
        chain.proceed(chain.request()).also { r -> if (r.request.method in OWN) r.headers.getDate("Date")?.let { if (!late(it.time)) engine.heard(it.time) } }
    }.build()
    /** For what takes longer than a photo. */
    private val patient = http.newBuilder().callTimeout(10, TimeUnit.MINUTES).readTimeout(60, TimeUnit.SECONDS).build()
    private val blossom = Blossom(http)
    private val heavy = Blossom(patient)
    private val dir: File get() = File(context.filesDir, "media").apply { mkdirs() }

    init {
        engine.mediaSink = { id, mime, bytes -> runCatching { save(id, mime, bytes).absolutePath }.getOrNull() }
    }

    fun newRecordingFile(ext: String = "m4a"): File = File(dir, "rec_${MessagingEngine.newId()}.$ext")

    suspend fun sendVoice(conversationId: String, file: File, durationMs: Long, waveform: List<Int>, replyTo: String?, threadRoot: String? = null) =
        withContext(Dispatchers.IO) {
            val body = ship(file.readBytes(), Body.Media(mime = "audio/mp4", size = file.length(), durationMs = durationMs, waveform = waveform, replyTo = replyTo, threadRoot = threadRoot))
            keep(engine.sendMedia(conversationId, body, file.absolutePath), conversationId, body, file)
        }

    suspend fun sendImage(conversationId: String, uri: Uri, caption: String, replyTo: String?, threadRoot: String? = null) = withContext(Dispatchers.IO) {
        val (jpeg, w, h) = compress(uri)
        sendJpeg(conversationId, jpeg, w, h, caption, replyTo, threadRoot)
    }

    /** Sends a finished picture as it is, for instance one drawn into. */
    suspend fun sendJpeg(conversationId: String, jpeg: ByteArray, w: Int, h: Int, caption: String, replyTo: String?, threadRoot: String? = null, /** See [Body.Media.pack]. */ pack: String? = null) = withContext(Dispatchers.IO) {
        val local = File(dir, "img_${MessagingEngine.newId()}.jpg").apply { writeBytes(jpeg) }
        val base = Body.Media(mime = "image/jpeg", size = jpeg.size.toLong(), caption = caption.trim(), width = w, height = h, replyTo = replyTo, threadRoot = threadRoot, pack = pack)
        val body = ship(jpeg, base)
        keep(engine.sendMedia(conversationId, body, local.absolutePath), conversationId, body, local)
    }

    /** A video shot as a circle. It arrives by itself, like a voice message. */
    suspend fun sendRound(conversationId: String, video: File, durationMs: Long, replyTo: String?, threadRoot: String? = null) = withContext(Dispatchers.IO) {
        val look = look(video, "video/mp4")
        val body = ship(video.readBytes(), Body.Media(mime = "video/mp4", size = video.length(), width = look?.width, height = look?.height, durationMs = durationMs, replyTo = replyTo, threadRoot = threadRoot, fxw = Fx.Round.wire()))
        keep(engine.sendMedia(conversationId, body, video.absolutePath), conversationId, body, video)
    }

    /** Puts [bytes] into the message, or on a media server if they are too many. */
    private suspend fun ship(bytes: ByteArray, base: Body.Media): Body.Media =
        if (bytes.size <= INLINE_LIMIT) base.copy(inline = bytes) else stow(bytes, base).copy(root = Pieces.of(bytes).root)

    /** Puts [bytes] on a media server, however few they are. */
    internal suspend fun stow(bytes: ByteArray, base: Body.Media): Body.Media = upload(bytes).let { base.copy(url = it.url, sha256 = it.sha256, key = it.key) }

    // ───────────────────────── files ─────────────────────────

    /**
     * Offers a file. Only its name, size and fingerprint leave the phone; the file itself goes straight to whoever
     * asks for it. A copy is kept, because the original may be moved or deleted before that.
     */
    suspend fun sendFile(conversationId: String, uri: Uri, replyTo: String?, threadRoot: String? = null, onProgress: (Float) -> Unit = {}): String = withContext(Dispatchers.IO) {
        val (name, expected) = describe(uri)
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        if (expected > Pieces.MAX_FILE) throw FetchMediaException("That file is too big. 8 GB is the most.")
        if (dir.usableSpace < expected + SPARE) throw FetchMediaException("There isn't enough free space for a copy of that file")
        val temp = File(filesDir, "new_${MessagingEngine.newId()}")
        try {
            val sum = context.contentResolver.openInputStream(uri)?.use { from ->
                temp.outputStream().use { to -> Pieces.copy(from, to) { if (expected > 0) onProgress((it.toFloat() / expected).coerceAtMost(1f)) } }
            } ?: throw FetchMediaException("Couldn't read that file")
            if (sum.size == 0L) throw FetchMediaException("That file is empty")
            val file = home(sum.root, name)
            if (file.exists()) temp.delete() else { file.parentFile?.mkdirs(); if (!temp.takePlaceOf(file)) throw FetchMediaException("Couldn't keep a copy of that file") }
            val look = look(file, mime)
            val row = FileEntity(sum.root, name, mime, sum.size, "READY", file.absolutePath, sum.size, "", conversationId, System.currentTimeMillis())
            db.files().upsert(row)
            val id = engine.sendMedia(
                conversationId,
                Body.Media(
                    mime = mime, size = sum.size, caption = name, durationMs = look?.durationMs, width = look?.width, height = look?.height,
                    replyTo = replyTo, threadRoot = threadRoot, fxw = Fx.File(name, sum.root, look?.preview).wire(),
                ),
                file.absolutePath,
            )
            db.files().upsert(row.copy(messageId = id))
            id
        } finally {
            temp.delete()
        }
    }

    private val filesDir: File get() = File(dir, "files").apply { mkdirs() }
    private fun home(hash: String, name: String) = File(File(filesDir, hash.take(40)), safeName(name))

    /** Its name and how big it says it is, or 0. */
    fun describe(uri: Uri): Pair<String, Long> {
        val row = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) (c.getString(0) ?: "file") to (if (c.isNull(1)) 0L else c.getLong(1)) else null
            }
        }.getOrNull()
        return row?.let { safeName(it.first) to it.second } ?: (safeName(uri.lastPathSegment ?: "file") to 0L)
    }

    private class Look(val width: Int?, val height: Int?, val durationMs: Long?, val preview: ByteArray?)

    /** What a picture or a video shows before anybody loads it. */
    private fun look(file: File, mime: String): Look? = runCatching {
        when {
            mime.startsWith("video") -> MediaMetadataRetriever().let { r ->
                try {
                    r.setDataSource(file.absolutePath)
                    fun number(key: Int) = r.extractMetadata(key)?.toLongOrNull()
                    val turned = (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0) % 180 != 0L
                    val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt()
                    val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt()
                    val ms = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    Look(if (turned) h else w, if (turned) w else h, ms, r.getFrameAtTime(minOf(1_000_000L, (ms ?: 0) * 500))?.let(::small))
                } finally { r.release() }
            }
            mime.startsWith("image") -> {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, o)
                var sample = 1
                while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 320) sample *= 2
                val b = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
                val turn = ExifInterface(file.absolutePath).rotationDegrees
                val up = if (turn == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
                if (turn % 180 == 0) Look(o.outWidth, o.outHeight, null, small(up)) else Look(o.outHeight, o.outWidth, null, small(up))
            }
            mime.startsWith("audio") -> MediaMetadataRetriever().let { r -> try { r.setDataSource(file.absolutePath); Look(null, null, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(), null) } finally { r.release() } }
            else -> null
        }
    }.getOrNull()

    internal fun small(b: Bitmap): ByteArray? {
        for ((side, q) in listOf(280 to 55, 200 to 50, 140 to 45)) {
            val k = minOf(1f, side.toFloat() / maxOf(b.width, b.height))
            val s = Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
            val out = ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
            if (out.size <= PREVIEW) return out
        }
        return null
    }

    /** Remembers which bytes a message stands for, so others in the chat can get them from us. */
    private suspend fun keep(messageId: String, conversationId: String, body: Body.Media, file: File) {
        val root = body.root ?: return
        db.files().upsert(FileEntity(root, file.name, body.mime, body.size, "READY", file.absolutePath, body.size, messageId, conversationId, System.currentTimeMillis()))
    }

    /** Puts the file of a message on the list of things to get, unless it is bigger than [most]. */
    suspend fun wantFile(messageId: String, most: Long = Pieces.MAX_FILE) = withContext(Dispatchers.IO) {
        val m = messages.get(messageId) ?: throw FetchMediaException("That message is gone")
        val hash = m.fxRef ?: throw FetchMediaException("There is no file in that message")
        val a = AttachmentCodec.decode(m.attachmentJson) ?: return@withContext
        val known = db.files().get(hash)
        if (known?.state == "READY" && known.path?.let { File(it).exists() } == true) return@withContext
        if (a.size <= 0 || a.size > most) throw FetchMediaException("That file can't be loaded")
        if (dir.usableSpace < a.size - (known?.done ?: 0) + SPARE) throw FetchMediaException("There isn't enough free space for it")
        db.files().upsert(FileEntity(hash, safeName(a.caption.ifEmpty { "file" }), a.mime, a.size, "WAITING", null, known?.takeIf { it.state != "READY" }?.done ?: 0, messageId, m.conversationId, System.currentTimeMillis()))
    }

    fun partOf(hash: String) = File(filesDir, "${hash.take(40)}.part")

    /** The last piece is here: gives the file its name and tells every message that has it. */
    suspend fun arrived(f: FileEntity) = withContext(Dispatchers.IO) {
        val file = home(f.hash, f.name)
        file.parentFile?.mkdirs()
        if (!partOf(f.hash).takePlaceOf(file)) throw IOException("Couldn't keep the file")
        db.files().upsert(f.copy(state = "READY", path = file.absolutePath, done = f.size, updatedAt = System.currentTimeMillis()))
        messages.withFile(f.hash).forEach { m ->
            AttachmentCodec.decode(m.attachmentJson)?.let { messages.setAttachment(m.id, it.copy(localPath = file.absolutePath).encode()) }
        }
    }

    /** Lets go of files whose last message is gone, and forgets the ones Android or a restored backup lost. */
    suspend fun tidyFiles() = withContext(Dispatchers.IO) {
        val old = System.currentTimeMillis() - 600_000
        db.files().all().forEach { f ->
            val lost = f.state == "READY" && f.path?.let { File(it).exists() } != true
            if (lost || f.updatedAt < old && messages.withFile(f.hash).isEmpty()) {
                f.path?.let { File(it).delete() }
                partOf(f.hash).delete()
                File(filesDir, f.hash.take(40)).delete()
                db.files().delete(f.hash)
            }
        }
    }

    /** Small things that always fit into the message: stickers and sounds. */
    suspend fun sendSmall(conversationId: String, mime: String, bytes: ByteArray, fx: Fx, width: Int? = null, height: Int? = null, durationMs: Long? = null, replyTo: String? = null, threadRoot: String? = null, forwarded: Boolean = false) =
        withContext(Dispatchers.IO) {
            if (bytes.size > INLINE_LIMIT) throw FetchMediaException("That's too big to send this way")
            val local = save("own_${MessagingEngine.newId()}", mime, bytes)
            engine.sendMedia(
                conversationId,
                Body.Media(mime = mime, size = bytes.size.toLong(), inline = bytes, width = width, height = height, durationMs = durationMs, replyTo = replyTo, threadRoot = threadRoot, fxw = fx.wire(), forwarded = forwarded),
                local.absolutePath,
            )
        }

    /** Takes a photo as a background to try out, upright and without what else its file tells, and says how to name it. */
    suspend fun draftBackground(uri: Uri): String = withContext(Dispatchers.IO) {
        val jpeg = compress(uri, MAX_BACKGROUND, 88).first
        drafts.listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 86_400_000) it.delete() }
        "image:" + File(drafts, "${MessagingEngine.newId()}.jpg").apply { writeBytes(jpeg) }.absolutePath
    }
    private val drafts: File get() = File(context.cacheDir, "backgrounds").apply { mkdirs() }

    /** Keeps what [draftBackground] made as our own background of a chat. */
    suspend fun adoptBackground(conversationId: String, background: String?): String? = withContext(Dispatchers.IO) {
        val from = background?.takeIf { it.startsWith("image:") }?.let { File(it.removePrefix("image:").substringBefore('?')) } ?: return@withContext background
        if (from.parentFile != drafts) return@withContext background
        val file = File(File(context.filesDir, "backgrounds").apply { mkdirs() }, "$conversationId.jpg".replace(':', '_'))
        from.copyTo(file, overwrite = true)
        // The same name every time: the number tells a new picture from the old one.
        "image:${file.absolutePath}?v=${System.currentTimeMillis()}"
    }

    /**
     * Makes this the look of the chat for everybody in it. [background] is a preset, the photo [draftBackground] made,
     * or what the chat shares already, so that only the [look] changes.
     */
    suspend fun shareLook(conversationId: String, background: String?, look: ChatLook) = withContext(Dispatchers.IO) {
        val conv = conversations.get(conversationId) ?: return@withContext
        val same = background == conv.sharedBackground
        when {
            background == null || background.startsWith("preset:") -> engine.setShared(conversationId, background.orEmpty(), look = look)
            background.startsWith(MessagingEngine.REMOTE) -> engine.setShared(conversationId, "", decode(background.removePrefix(MessagingEngine.REMOTE)), look = look)
            same && conv.sharedPicture != null -> engine.setShared(conversationId, "", decode(conv.sharedPicture), look = look)
            !background.startsWith("image:") -> throw FetchMediaException("The picture is still on its way. Try again in a moment")
            else -> {
                val from = File(background.removePrefix("image:").substringBefore('?'))
                val jpeg = from.readBytes()
                val local = if (same) from else File(dir, "shared_${MessagingEngine.newId()}.jpg").apply { writeBytes(jpeg) }
                val body = ship(jpeg, Body.Media(mime = "image/jpeg", size = jpeg.size.toLong())).copy(root = null)
                engine.setShared(conversationId, "", body, local.absolutePath, look)
            }
        }
    }

    private fun decode(text: String?): Body.Media? = text?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it) }.getOrNull() } as? Body.Media

    /** Fetches a shared background somebody else set. */
    suspend fun fetchBackground(conversationId: String): Unit = withContext(Dispatchers.IO) {
        val conv = conversations.get(conversationId) ?: return@withContext
        val value = conv.sharedBackground?.takeIf { it.startsWith(MessagingEngine.REMOTE) } ?: return@withContext
        val b = decode(value.removePrefix(MessagingEngine.REMOTE)) ?: return@withContext
        val plain = b.inline ?: download(b.url ?: return@withContext, b.key ?: return@withContext, b.sha256) ?: return@withContext
        val file = File(dir, "shared_${MessagingEngine.newId()}.jpg").apply { writeBytes(plain) }
        conversations.fillShared(conversationId, "image:${file.absolutePath}", conv.sharedAt)
    }

    /** A server that is behind our own clock isn't believed by itself: a photo would count for a day that is over. */
    private fun late(said: Long) = said < System.currentTimeMillis() - 600_000

    /** Asks the media servers for the time until one isn't [late]. If all of them are, it is our clock that is wrong. False if none can be reached. */
    internal suspend fun askTime(): Boolean = withContext(Dispatchers.IO) {
        val quick = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        var reached = false
        var behind: Pair<Long, Long>? = null
        for (url in (listOf(settings.current().blossomServer) + Blossom.SERVERS).filter { it.isNotBlank() }.distinct()) {
            val answer = runCatching { quick.newCall(Request.Builder().url(url).head().build()).execute().use { it.headers.getDate("Date")?.time } }
            if (answer.isFailure) continue
            reached = true
            val said = answer.getOrNull() ?: continue
            if (!late(said)) { engine.heard(said); return@withContext true }
            if (behind == null) behind = said to android.os.SystemClock.elapsedRealtime()
        }
        behind?.let { (said, at) -> engine.heard(said + android.os.SystemClock.elapsedRealtime() - at) }
        reached
    }

    /** Null if the server doesn't have it, or has something else. [most]: the most bytes worth waiting for. */
    internal fun download(url: String, key: ByteArray, hash: String?, most: Long = Long.MAX_VALUE): ByteArray? {
        val cipher = (if (most in LARGE..<Long.MAX_VALUE) patient else http).newCall(Request.Builder().url(url).build()).execute().use { r ->
            val b = r.body
            if (!r.isSuccessful || b == null) return null
            if (most == Long.MAX_VALUE) b.bytes() else b.source().run { if (request(most + SEAL + 1)) return null; readByteArray() }
        }
        if (hash != null && sha256(cipher).toHex() != hash) return null
        return runCatching { XChaCha20Poly1305.open(key, cipher) }.getOrNull()
    }

    /** Returns a local file for the attachment of [messageId], downloading and decrypting it if needed. */
    suspend fun fetch(messageId: String): File? = withContext(Dispatchers.IO) {
        val m = messages.get(messageId) ?: return@withContext null
        val a = AttachmentCodec.decode(m.attachmentJson) ?: return@withContext null
        a.localPath?.let { File(it) }?.takeIf { it.exists() }?.let { return@withContext it }
        val url = a.remoteUrl
        val key = a.key?.unb64()
        if ((url == null || key == null) && line.phone == null) return@withContext null
        val plain = (if (url != null && key != null) runCatching { download(url, key, a.sha256) }.getOrElse { if (line.phone == null) throw it else null } else null) ?: line.phone?.load(IN_MESSAGE, messageId)
        if (plain == null) {
            // The media server forgot it. Somebody in the chat may still have it.
            if (m.fxRef != null) runCatching { wantFile(messageId) }
            return@withContext null
        }
        val file = save(messageId, a.mime, plain)
        messages.setAttachment(m.id, a.copy(localPath = file.absolutePath).encode())
        m.fxRef?.takeIf { it == Pieces.of(plain).root }?.let { db.files().upsert(FileEntity(it, file.name, a.mime, plain.size.toLong(), "READY", file.absolutePath, plain.size.toLong(), m.id, m.conversationId, System.currentTimeMillis())) }
        file
    }

    // ───────────────────────── between a phone and a computer ─────────────────────────

    /** Keeps a picture used as a background under a name made from what is in it, the same on both devices. */
    fun keepBackground(path: String): Pair<String, ByteArray> = File(path.substringBefore('?')).readBytes().let { keepBackground(it) to it }
    fun keepBackground(bytes: ByteArray): String = File(dir, "bg_${sha256(bytes).toHex().take(24)}.jpg").apply { if (!exists()) writeBytes(bytes) }.absolutePath
    /** Where a file of the phone called [name] goes here. */
    fun placeFor(name: String): File = File(dir, safeName(name))

    fun wipe() {
        dir.deleteRecursively()
        File(context.filesDir, "stories").deleteRecursively()
        // Photos taken but not sent, and backgrounds that were only tried out.
        File(context.cacheDir, "photos").deleteRecursively()
        drafts.deleteRecursively()
    }

    private data class Uploaded(val url: String, val sha256: String, val key: ByteArray)

    private suspend fun upload(plain: ByteArray): Uploaded {
        val key = Rand.bytes(32)
        val cipher = XChaCha20Poly1305.seal(key, plain)
        val hash = sha256(cipher).toHex()
        val url = try {
            (if (cipher.size > LARGE) heavy else blossom).upload(cipher, settings.current().blossomServer)
        } catch (e: IOException) {
            throw FetchMediaException("Couldn't upload it: ${e.message}. Try again, or set another media server in Settings.")
        }
        return Uploaded(url, hash, key)
    }

    private fun compress(uri: Uri, most: Int = MAX_IMAGE, quality: Int = 82): Triple<ByteArray, Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > most * 2 || bounds.outHeight / sample > most * 2) sample *= 2
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw FetchMediaException("Couldn't read that image")
        val rotation = context.contentResolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        val scale = minOf(1f, most.toFloat() / maxOf(raw.width, raw.height))
        val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation) }
        // Re-encoding drops EXIF metadata such as GPS location.
        val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Triple(out.toByteArray(), bmp.width, bmp.height)
    }

    private fun save(id: String, mime: String, bytes: ByteArray): File {
        val ext = when {
            mime.startsWith("image") -> "jpg"
            mime.startsWith("audio") -> "m4a"
            mime.startsWith("video") -> "mp4"
            else -> "bin"
        }
        return File(dir, "$id.$ext").apply { writeBytes(bytes) }
    }

    companion object {
        private val OWN = setOf("PUT", "HEAD")
        /** Base64 is applied three times on the way out; above this an event would pass the 64 KB many relays allow. */
        const val INLINE_LIMIT = 20 * 1024
        const val MAX_IMAGE = 1600
        private const val LARGE = 10L * 1024 * 1024
        /** A background fills a computer's whole window. */
        const val MAX_BACKGROUND = 2560
        /** What a linked computer asks its phone for: the file of a message. */
        const val IN_MESSAGE = "message"
        /** What encrypting adds at most. */
        private const val SEAL = 64
        /** Bytes a file's little picture may take up in its message. */
        private const val PREVIEW = 7_000
        /** Free space left alone, so the phone doesn't choke. */
        private const val SPARE = 100L * 1024 * 1024

        /** A name that is only a name, whatever the other side called it. */
        fun safeName(name: String): String {
            val clean = name.substringAfterLast('/').substringAfterLast('\\').filter { it.code >= 32 && it !in "<>:\"|?*\u202e\u202d\u2066\u2067" }.trim().trim('.')
            if (clean.length <= 100) return clean.ifEmpty { "file" }
            val ext = clean.substringAfterLast('.', "").take(12)
            return clean.take(100 - ext.length - 1) + if (ext.isEmpty()) "" else ".$ext"
        }
    }
}

class FetchMediaException(message: String) : Exception(message)
