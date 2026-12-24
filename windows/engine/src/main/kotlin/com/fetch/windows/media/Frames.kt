package com.fetch.windows.media

import android.graphics.Bitmap
import dev.onvoid.webrtc.media.FourCC
import dev.onvoid.webrtc.media.video.VideoBufferConverter
import dev.onvoid.webrtc.media.video.VideoFrame
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/** A frame of a call or a camera as a bitmap, the right way up. */
fun VideoFrame.picture(): Bitmap {
    val w = buffer.width; val h = buffer.height
    val raw = ByteArray(w * h * 4)
    // WebRTC names colours from the highest byte down: its ARGB is what Skia calls BGRA.
    VideoBufferConverter.convertFromI420(buffer, raw, FourCC.ARGB)
    val b = org.jetbrains.skia.Bitmap()
    b.installPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), raw, w * 4)
    b.setImmutable()
    return Av.turned(Bitmap(b), rotation)
}
