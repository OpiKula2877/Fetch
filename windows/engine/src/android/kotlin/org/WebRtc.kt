package org.webrtc

typealias VideoTrack = dev.onvoid.webrtc.media.video.VideoTrack

/** Pictures come as plain memory on Windows, so nothing has to be shared between them and the screen. */
class EglBase {
    object Context
    val eglBaseContext = Context
}
