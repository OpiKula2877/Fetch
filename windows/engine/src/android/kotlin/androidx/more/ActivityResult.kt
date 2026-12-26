package androidx.activity.result.contract

import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import com.fetch.windows.Files

interface ActivityResultContract<I, O> { suspend fun ask(input: I): O }

object ActivityResultContracts {
    /** Always allowed: Windows itself decides about the microphone and the camera. */
    class RequestPermission : ActivityResultContract<String, Boolean> { override suspend fun ask(input: String) = true }
    class RequestMultiplePermissions : ActivityResultContract<Array<String>, Map<String, Boolean>> { override suspend fun ask(input: Array<String>) = input.associateWith { true } }

    class OpenDocument : ActivityResultContract<Array<String>, Uri?> {
        override suspend fun ask(input: Array<String>): Uri? = Files.open(Files.kinds(input.toList()))?.let(Uri::fromFile)
    }

    class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>> {
        override suspend fun ask(input: Array<String>): List<Uri> = Files.openMany(Files.kinds(input.toList()), MOST).map(Uri::fromFile)
        private companion object { const val MOST = 20 }
    }

    class CreateDocument(private val mime: String) : ActivityResultContract<String, Uri?> {
        override suspend fun ask(input: String): Uri? = Files.save(input)?.let(Uri::fromFile)
    }

    class PickVisualMedia : ActivityResultContract<PickVisualMediaRequest, Uri?> {
        override suspend fun ask(input: PickVisualMediaRequest): Uri? = Files.open(input.type.kinds)?.let(Uri::fromFile)

        sealed interface VisualMediaType
        data object ImageOnly : VisualMediaType
        data object ImageAndVideo : VisualMediaType
        data object VideoOnly : VisualMediaType
        data class SingleMimeType(val mime: String) : VisualMediaType
    }

    class PickMultipleVisualMedia(private val maxItems: Int) : ActivityResultContract<PickVisualMediaRequest, List<Uri>> {
        override suspend fun ask(input: PickVisualMediaRequest): List<Uri> = Files.openMany(input.type.kinds, maxItems).map(Uri::fromFile)
    }

    private val PickVisualMedia.VisualMediaType.kinds: List<String>?
        get() = when (this) {
            PickVisualMedia.ImageOnly -> Files.PICTURES
            PickVisualMedia.ImageAndVideo -> Files.PICTURES + Files.VIDEOS
            PickVisualMedia.VideoOnly -> Files.VIDEOS
            is PickVisualMedia.SingleMimeType -> Files.kinds(listOf(mime))
        }
}
