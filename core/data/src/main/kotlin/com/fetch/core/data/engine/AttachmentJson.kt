package com.fetch.core.data.engine

import com.fetch.core.model.Attachment
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The longest name of a pack anybody may give us. */
internal const val MAX_PACK = 64

@Serializable
internal data class AttachmentJ(
    val mime: String,
    val size: Long,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val localPath: String? = null,
    val remoteUrl: String? = null,
    val sha256: String? = null,
    val key: String? = null,
    val waveform: List<Int>? = null,
    val caption: String = "",
    val pack: String? = null,
) {
    fun toModel() = Attachment(mime, size, durationMs, width, height, localPath, remoteUrl, sha256, key, waveform, pack)

    fun encode(): String = AttachmentCodec.json.encodeToString(serializer(), this)
}

internal object AttachmentCodec {
    val json = Json { ignoreUnknownKeys = true }
    fun decode(text: String?): AttachmentJ? = text?.let { runCatching { json.decodeFromString(AttachmentJ.serializer(), it) }.getOrNull() }
}
