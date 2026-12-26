@file:Suppress("unused", "UNUSED_PARAMETER")

package android.media

import android.graphics.Bitmap
import com.fetch.core.data.AudioFiles
import com.fetch.core.data.Pcm
import com.fetch.windows.media.Av
import com.fetch.windows.media.Speaker
import java.io.File
import java.io.InputStream

object AudioManager {
    const val RINGER_MODE_NORMAL = 2
    val ringerMode get() = RINGER_MODE_NORMAL
}

class AudioAttributes private constructor() {
    class Builder { fun setUsage(u: Int) = this; fun setContentType(t: Int) = this; fun build() = AudioAttributes() }
    companion object {
        const val USAGE_GAME = 14
        const val USAGE_VOICE_COMMUNICATION = 2
        const val USAGE_ASSISTANCE_SONIFICATION = 13
        const val CONTENT_TYPE_SONIFICATION = 4
    }
}

class AudioFormat private constructor(val rate: Int) {
    class Builder {
        private var rate = 44_100
        fun setSampleRate(r: Int) = apply { rate = r }
        fun setEncoding(e: Int) = this
        fun setChannelMask(m: Int) = this
        fun build() = AudioFormat(rate)
    }
    companion object {
        const val ENCODING_PCM_16BIT = 2
        const val CHANNEL_OUT_MONO = 4
    }
}

/** A short sound held in memory, played once. */
class AudioTrack private constructor(private val rate: Int) {
    interface OnPlaybackPositionUpdateListener { fun onMarkerReached(t: AudioTrack); fun onPeriodicNotification(t: AudioTrack) }

    private var samples = ShortArray(0)
    private var volume = 1f
    private var listener: OnPlaybackPositionUpdateListener? = null
    private var speaker: Speaker? = null
    @JvmField var notificationMarkerPosition = 0

    fun write(from: ShortArray, offset: Int, count: Int): Int { samples = from.copyOfRange(offset, offset + count); return count }
    fun setVolume(v: Float): Int { volume = v; return 0 }
    fun setPlaybackPositionUpdateListener(l: OnPlaybackPositionUpdateListener) { listener = l }
    fun play() { speaker = Speaker(samples, rate, volume) { listener?.onMarkerReached(this) }.also { it.start() } }
    fun pause() { speaker?.pause() }
    fun stop() { speaker?.close() }
    fun flush() = Unit
    fun release() { speaker?.close(); speaker = null }

    class Builder {
        private var rate = 44_100
        fun setAudioAttributes(a: AudioAttributes) = this
        fun setAudioFormat(f: AudioFormat) = apply { rate = f.rate }
        fun setTransferMode(m: Int) = this
        fun setBufferSizeInBytes(n: Int) = this
        fun build() = AudioTrack(rate)
    }
    companion object { const val MODE_STATIC = 0 }
}

/** Plays sound files. Moving pictures have their own player, see Film. */
class MediaPlayer {
    private var file: File? = null
    private var pcm: Pcm? = null
    private var speaker: Speaker? = null
    private var onEnd: (() -> Unit)? = null
    val duration: Int get() = pcm?.durationMs?.toInt() ?: 0
    val currentPosition: Int get() = speaker?.positionMs?.toInt() ?: 0
    val isPlaying: Boolean get() = speaker?.playing == true
    fun setDataSource(path: String) { file = File(path) }
    fun setOnCompletionListener(l: (MediaPlayer) -> Unit) { onEnd = { l(this) } }
    fun prepare() { pcm = AudioFiles.decode(file!!) }
    fun start() { val p = pcm ?: return; (speaker ?: Speaker(p.samples, p.rate, 1f) { onEnd?.invoke() }.also { speaker = it }).start() }
    fun pause() { speaker?.pause() }
    fun stop() { speaker?.close() }
    fun release() { speaker?.close(); speaker = null }
}

/** The microphone into an .m4a file. */
class MediaRecorder(context: android.content.Context? = null) {
    object AudioSource { const val MIC = 1 }
    object OutputFormat { const val MPEG_4 = 2 }
    object AudioEncoder { const val AAC = 3 }

    private var rate = 32_000
    private var bits = 32_000
    private var most = Int.MAX_VALUE
    private var file: File? = null
    private var mic: com.fetch.windows.media.Microphone? = null
    val maxAmplitude: Int get() = mic?.takeLoudest() ?: 0
    fun setAudioSource(s: Int) = Unit
    fun setOutputFormat(f: Int) = Unit
    fun setAudioEncoder(e: Int) = Unit
    fun setAudioChannels(n: Int) = Unit
    fun setAudioSamplingRate(r: Int) { rate = r }
    fun setAudioEncodingBitRate(b: Int) { bits = b }
    fun setMaxDuration(ms: Int) { most = ms }
    fun setOutputFile(path: String) { file = File(path) }
    fun prepare() { mic = com.fetch.windows.media.Microphone(rate, most.toLong()) }
    fun start() { mic!!.start() }
    fun stop() { val m = mic ?: return; mic = null; AudioFiles.encode(Pcm(m.finish(), rate), file!!, bits) }
    fun release() { mic?.finish(); mic = null }
}

class MediaMetadataRetriever {
    private var file: File? = null
    private val facts by lazy { Av.facts(file!!) }
    private val tags by lazy { Av.tags(file!!) }
    fun setDataSource(path: String) { file = File(path) }
    fun setDataSource(context: android.content.Context, uri: android.net.Uri) { file = uri.file }
    val embeddedPicture: ByteArray? get() = tags.cover
    fun extractMetadata(key: Int): String? = when (key) {
        METADATA_KEY_TITLE -> tags.title
        METADATA_KEY_ARTIST -> tags.artist
        METADATA_KEY_DURATION -> facts.durationMs?.toString()
        METADATA_KEY_VIDEO_WIDTH -> facts.width?.toString()
        METADATA_KEY_VIDEO_HEIGHT -> facts.height?.toString()
        METADATA_KEY_VIDEO_ROTATION -> facts.rotation.toString()
        else -> null
    }
    /** Upright, as on Android. */
    fun getFrameAtTime(us: Long): Bitmap? = Av.frame(file!!, us)
    fun release() = Unit

    companion object {
        const val METADATA_KEY_ARTIST = 2
        const val METADATA_KEY_TITLE = 7
        const val METADATA_KEY_DURATION = 9
        const val METADATA_KEY_VIDEO_WIDTH = 18
        const val METADATA_KEY_VIDEO_HEIGHT = 19
        const val METADATA_KEY_VIDEO_ROTATION = 24
    }
}

/** Which way up a photo was taken, read from its EXIF block. */
open class ExifInterface(stream: InputStream) {
    constructor(path: String) : this(File(path).inputStream())

    private val orientation = stream.use { runCatching { read(it.readNBytes(256 * 1024)) }.getOrNull() } ?: 1
    fun getAttributeInt(tag: String, otherwise: Int) = if (tag == TAG_ORIENTATION) orientation else otherwise
    val rotationDegrees: Int get() = when (orientation) { 6 -> 90; 3 -> 180; 8 -> 270; else -> 0 }

    private fun read(b: ByteArray): Int? {
        fun u8(i: Int) = b[i].toInt() and 255
        if (b.size < 4 || u8(0) != 0xFF || u8(1) != 0xD8) return null
        var i = 2
        while (i + 4 < b.size && u8(i) == 0xFF) {
            val kind = u8(i + 1); val size = (u8(i + 2) shl 8) or u8(i + 3)
            if (kind == 0xE1 && b.decodeToString(i + 4, i + 8) == "Exif") {
                val t = i + 10
                val little = u8(t) == 'I'.code
                fun u16(p: Int) = if (little) u8(p) or (u8(p + 1) shl 8) else (u8(p) shl 8) or u8(p + 1)
                fun u32(p: Int) = if (little) u16(p) or (u16(p + 2) shl 16) else (u16(p) shl 16) or u16(p + 2)
                val dir = t + u32(t + 4)
                repeat(u16(dir)) { n -> val e = dir + 2 + n * 12; if (u16(e) == 0x0112) return u16(e + 8) }
                return null
            }
            if (kind == 0xDA) return null
            i += 2 + size
        }
        return null
    }

    companion object {
        const val TAG_ORIENTATION = "Orientation"
        const val ORIENTATION_NORMAL = 1
        const val ORIENTATION_ROTATE_90 = 6
        const val ORIENTATION_ROTATE_180 = 3
        const val ORIENTATION_ROTATE_270 = 8
    }
}
