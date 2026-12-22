package com.fetch.core.designsystem

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/** Plays raw samples once. Effects keep quiet when the phone does. */
object Sfx {
    fun loud(context: Context): Boolean = context.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL

    /** Returns something to stop it with, or null when the phone is silent. */
    fun play(context: Context, pcm: ShortArray, rate: Int, volume: Float = 1f, always: Boolean = false): AudioTrack? {
        if (pcm.isEmpty() || !always && !loud(context)) return null
        return runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build().apply {
                    write(pcm, 0, pcm.size)
                    setVolume(volume)
                    notificationMarkerPosition = pcm.size - 1
                    setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                        override fun onMarkerReached(t: AudioTrack) { runCatching { t.release() } }
                        override fun onPeriodicNotification(t: AudioTrack) = Unit
                    })
                    play()
                }
        }.getOrNull()
    }

    fun stop(track: AudioTrack?) { track?.let { runCatching { it.pause(); it.release() } } }
}
