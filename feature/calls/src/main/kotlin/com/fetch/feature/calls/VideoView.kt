package com.fetch.feature.calls

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Draws one video track. A texture instead of WebRTC's own surface view, because a texture is a normal part
 * of the screen: it can have round corners, slide, fade and lie under text.
 */
@SuppressLint("ViewConstructor")
private class VideoTexture(context: Context, egl: EglBase.Context, private val onShape: (Float) -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener, VideoSink {
    private val renderer = EglRenderer("fetch").apply { init(egl, EglBase.CONFIG_PLAIN, GlRectDrawer()) }
    private var track: VideoTrack? = null
    private var shape = 0f
    private var released = false

    init { surfaceTextureListener = this }

    fun show(next: VideoTrack?) {
        if (track === next || released) return
        // A track that ended with its connection can't be touched any more.
        track?.let { runCatching { it.removeSink(this) } }
        track = next
        next?.let { runCatching { it.addSink(this) } }
    }

    fun mirror(on: Boolean) = renderer.setMirror(on)

    fun release() {
        if (released) return
        show(null)
        released = true
        renderer.release()
    }

    override fun onFrame(frame: VideoFrame) {
        val now = frame.rotatedWidth.toFloat() / frame.rotatedHeight
        if (now != shape) { shape = now; post { onShape(now) } }
        renderer.onFrame(frame)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (b > t) renderer.setLayoutAspectRatio((r - l).toFloat() / (b - t))
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = renderer.createEglSurface(s)
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = Unit
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        val done = CountDownLatch(1)
        renderer.releaseEglSurface(done::countDown)
        done.await(500, TimeUnit.MILLISECONDS)
        return true
    }
}

/** [fill] crops the picture to the space; otherwise all of it is shown, which a shared screen needs. */
@Composable
fun Video(track: VideoTrack?, egl: EglBase.Context, modifier: Modifier = Modifier, fill: Boolean = true, mirror: Boolean = false) {
    var shape by remember(track) { mutableFloatStateOf(0f) }
    Box(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { VideoTexture(it, egl) { ratio -> shape = ratio } },
            update = { it.show(track); it.mirror(mirror) },
            onRelease = { it.release() },
            modifier = if (fill || shape == 0f) Modifier.fillMaxSize() else Modifier.aspectRatio(shape),
        )
    }
}
