package com.fetch.core.call

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.fetch.core.common.SystemClock
import com.fetch.core.data.LibraryRepository
import com.fetch.core.datastore.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** Somebody played something. */
data class Heard(val who: String, val sound: String)

/**
 * Sounds in calls: the board everybody can press, and the ones people walk in with. They travel next to the
 * voices, from phone to phone, and each phone plays them itself, so they sound right even over a bad line.
 */
class SoundBoard internal constructor(
    private val scope: CoroutineScope,
    private val library: LibraryRepository,
    private val settings: SettingsStore,
    private val state: () -> CallState?,
    private val send: (peer: String, data: ByteArray, binary: Boolean) -> Unit,
) {
    private val cache = SoundCache()
    private val talks = HashMap<String, SoundTalk>()
    private val greeted = HashSet<String>()
    private var call: String? = null
    private var joinedAt = 0L
    private var entered = false
    @Volatile private var hearEntrances = true
    @Volatile private var hearBoard = true

    private val _heard = MutableSharedFlow<Heard>(extraBufferCapacity = 8)
    val heard: SharedFlow<Heard> = _heard.asSharedFlow()

    init {
        scope.launch { settings.settings.collect { hearEntrances = it.hearEntrances; hearBoard = it.hearBoard } }
    }

    /** Plays a sound for everybody in the call, us included. */
    fun play(name: String, data: ByteArray) = scope.launch {
        val s = state()?.takeIf { it.live && it.maySpeak } ?: return@launch
        s.people.filter { it.link == LinkState.CONNECTED && it.media.sounds }.forEach { talk(it.id).play(name, data) }
        sound(data)
    }

    internal suspend fun follow(s: CallState?) {
        if (s == null || !s.live) { call = null; talks.clear(); greeted.clear(); return }
        if (s.call != call) { call = s.call; joinedAt = SystemClock.now(); entered = false; talks.clear(); greeted.clear() }
        // Those who were gone and came back have a new channel.
        val here = s.people.filter { it.link == LinkState.CONNECTED }.map { it.id }.toSet()
        talks.keys.retainAll(here)
        if (s.kind == CallKind.DIRECT || !s.maySpeak) return
        val fresh = s.people.filter { it.link == LinkState.CONNECTED && it.media.sounds && greeted.add(it.id) }
        // Only on our way in. Those who come later bring their own.
        if (fresh.isEmpty() || SystemClock.now() - joinedAt > ON_THE_WAY_IN) return
        val mine = settings.current().entrance.takeIf { it.isNotEmpty() }?.let { library.clip(it) } ?: return
        fresh.forEach { talk(it.id).play(mine.name, mine.data, entrance = true) }
        if (!entered) { entered = true; sound(mine.data) }
    }

    internal fun onMessage(peer: String, data: ByteArray, binary: Boolean) = scope.launch {
        val p = state()?.people?.firstOrNull { it.id == peer }?.takeIf { it.maySpeak } ?: return@launch
        val t = talk(p.id)
        if (binary) t.onBytes(data) else if (data.size < 1_000) t.onText(data.decodeToString())
    }

    private fun talk(peer: String) = talks.getOrPut(peer) {
        SoundTalk({ d, binary -> send(peer, d, binary) }, cache, SystemClock::now, { entrance -> if (entrance) hearEntrances else hearBoard }) { name, data, _ ->
            _heard.tryEmit(Heard(state()?.people?.firstOrNull { it.id == peer }?.name ?: return@SoundTalk, name))
            sound(data)
        }
    }

    /** Through the call's own output, so it follows the headset and the echo canceller knows it. */
    private fun sound(data: ByteArray) {
        scope.launch {
            val pcm = library.samples(data) ?: return@launch
            if (pcm.samples.isEmpty()) return@launch
            runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(pcm.rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.samples.size * 2).build().apply {
                        write(pcm.samples, 0, pcm.samples.size)
                        setVolume(0.7f)
                        play()
                        scope.launch { kotlinx.coroutines.delay(pcm.durationMs + 300); runCatching { release() } }
                    }
            }
        }
    }

    private companion object {
        /** Connections come up one after another. */
        const val ON_THE_WAY_IN = 25_000L
    }
}
