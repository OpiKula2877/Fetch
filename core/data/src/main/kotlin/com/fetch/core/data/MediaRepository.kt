package com.fetch.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.crypto.unb64
import com.fetch.core.data.engine.AttachmentCodec
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.database.MessageDao
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.nostr.Blossom
import com.fetch.core.protocol.Body
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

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
    private val settings: SettingsStore,
) {
    private val http = OkHttpClient.Builder().callTimeout(120, TimeUnit.SECONDS).build()
    private val blossom = Blossom(http)
    private val dir: File get() = File(context.filesDir, "media").apply { mkdirs() }

    init {
        engine.mediaSink = { id, mime, bytes -> runCatching { save(id, mime, bytes).absolutePath }.getOrNull() }
    }

    fun newRecordingFile(): File = File(dir, "rec_${MessagingEngine.newId()}.m4a")

    suspend fun sendVoice(conversationId: String, file: File, durationMs: Long, waveform: List<Int>, replyTo: String?, threadRoot: String? = null) =
        withContext(Dispatchers.IO) {
            val bytes = file.readBytes()
            val body = if (bytes.size <= INLINE_LIMIT) {
                Body.Media(mime = "audio/mp4", size = bytes.size.toLong(), inline = bytes, durationMs = durationMs, waveform = waveform, replyTo = replyTo, threadRoot = threadRoot)
            } else {
                val up = upload(bytes)
                Body.Media(mime = "audio/mp4", size = bytes.size.toLong(), url = up.url, sha256 = up.sha256, key = up.key, durationMs = durationMs, waveform = waveform, replyTo = replyTo, threadRoot = threadRoot)
            }
            engine.sendMedia(conversationId, body, file.absolutePath)
        }

    suspend fun sendImage(conversationId: String, uri: Uri, caption: String, replyTo: String?, threadRoot: String? = null) = withContext(Dispatchers.IO) {
        val (jpeg, w, h) = compress(uri)
        val local = File(dir, "img_${MessagingEngine.newId()}.jpg").apply { writeBytes(jpeg) }
        val base = Body.Media(mime = "image/jpeg", size = jpeg.size.toLong(), caption = caption.trim(), width = w, height = h, replyTo = replyTo, threadRoot = threadRoot)
        val body = if (jpeg.size <= INLINE_LIMIT) base.copy(inline = jpeg) else upload(jpeg).let { base.copy(url = it.url, sha256 = it.sha256, key = it.key) }
        engine.sendMedia(conversationId, body, local.absolutePath)
    }

    /** Returns a local file for the attachment of [messageId], downloading and decrypting it if needed. */
    suspend fun fetch(messageId: String): File? = withContext(Dispatchers.IO) {
        val m = messages.get(messageId) ?: return@withContext null
        val a = AttachmentCodec.decode(m.attachmentJson) ?: return@withContext null
        a.localPath?.let { File(it) }?.takeIf { it.exists() }?.let { return@withContext it }
        val url = a.remoteUrl ?: return@withContext null
        val key = a.key?.unb64() ?: return@withContext null
        val cipher = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return@withContext null
            r.body?.bytes() ?: return@withContext null
        }
        if (a.sha256 != null && sha256(cipher).toHex() != a.sha256) return@withContext null
        val plain = runCatching { XChaCha20Poly1305.open(key, cipher) }.getOrNull() ?: return@withContext null
        val file = save(messageId, a.mime, plain)
        messages.upsert(m.copy(attachmentJson = a.copy(localPath = file.absolutePath).encode()))
        file
    }

    fun wipe() {
        dir.deleteRecursively()
    }

    private data class Uploaded(val url: String, val sha256: String, val key: ByteArray)

    private suspend fun upload(plain: ByteArray): Uploaded {
        val key = Rand.bytes(32)
        val cipher = XChaCha20Poly1305.seal(key, plain)
        val hash = sha256(cipher).toHex()
        val url = try {
            blossom.upload(cipher, settings.current().blossomServer)
        } catch (e: IOException) {
            throw FetchMediaException("Couldn't upload it: ${e.message}. Try again, or set another media server in Settings.")
        }
        return Uploaded(url, hash, key)
    }

    private fun compress(uri: Uri): Triple<ByteArray, Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > MAX_IMAGE * 2 || bounds.outHeight / sample > MAX_IMAGE * 2) sample *= 2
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
        val scale = minOf(1f, MAX_IMAGE.toFloat() / maxOf(raw.width, raw.height))
        val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation) }
        // Re-encoding drops EXIF metadata such as GPS location.
        val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return Triple(out.toByteArray(), bmp.width, bmp.height)
    }

    private fun save(id: String, mime: String, bytes: ByteArray): File {
        val ext = when {
            mime.startsWith("image") -> "jpg"
            mime.startsWith("audio") -> "m4a"
            else -> "bin"
        }
        return File(dir, "$id.$ext").apply { writeBytes(bytes) }
    }

    companion object {
        /** Base64 is applied three times on the way out; above this an event would pass the 64 KB many relays allow. */
        const val INLINE_LIMIT = 20 * 1024
        const val MAX_IMAGE = 1600
    }
}

class FetchMediaException(message: String) : Exception(message)
