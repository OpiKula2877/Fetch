package com.fetch.windows

import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import dev.onvoid.webrtc.media.video.VideoDesktopSource
import dev.onvoid.webrtc.media.video.VideoTrackSink
import java.util.concurrent.atomic.AtomicInteger

/** Looks at the real screens and windows and tells sizes only, never what is on them. Run by hand. */
object ScreensCheck {
    @JvmStatic fun main(args: Array<String>) {
        val all = Screens.all()
        println("${all.count { !it.grant.window }} screens, ${all.count { it.grant.window }} windows")
        val runtime = ProcessHandle.current().pid()
        all.forEach { s ->
            val began = System.currentTimeMillis()
            val p = Screens.picture(s)
            println("${if (s.grant.window) "window" else "screen"}: ${p?.let { "${it.width}x${it.height}" }} in ${System.currentTimeMillis() - began} ms")
        }
        repeat(60) { Screens.picture(all.first()) }
        println("60 more pictures, no crash, process $runtime")
        val module = HeadlessAudioDeviceModule()
        val factory = PeerConnectionFactory(module)
        all.filter { !it.grant.window }.take(1).plus(all.filter { it.grant.window }.take(1)).forEach { s ->
            val source = VideoDesktopSource()
            source.setSourceId(s.grant.id, s.grant.window); source.setFrameRate(15); source.setMaxFrameSize(1920, 1080)
            val track = factory.createVideoTrack("screen", source)
            val n = AtomicInteger(); var size = ""
            val sink = VideoTrackSink { f -> n.incrementAndGet(); size = "${f.buffer.width}x${f.buffer.height}" }
            track.addSink(sink); source.start(); Thread.sleep(3000); track.removeSink(sink); source.stop(); track.dispose(); source.dispose()
            println("shared ${if (s.grant.window) "window" else "screen"}: $n pictures in 3 s, $size")
        }
        println("exists: ${all.firstOrNull { it.grant.window }?.let { Win.exists(it.grant.id) }}, made up: ${Win.exists(123456789)}")
        println("undisturbed: ${Win.undisturbed()}")
        Runtime.getRuntime().halt(0)
    }
}
