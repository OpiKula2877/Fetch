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

    class CreateDocument(private val mime: String) : ActivityResultContract<String, Uri?> {
        override suspend fun ask(input: String): Uri? = Files.save(input)?.let(Uri::fromFile)
    }

    class PickVisualMedia : ActivityResultContract<PickVisualMediaRequest, Uri?> {
        override suspend fun ask(input: PickVisualMediaRequest): Uri? = Files.open(
            when (val t = input.type) {
                ImageOnly -> Files.PICTURES
                ImageAndVideo -> Files.PICTURES + Files.VIDEOS
                VideoOnly -> Files.VIDEOS
                is SingleMimeType -> Files.kinds(listOf(t.mime))
            },
        )?.let(Uri::fromFile)

        sealed interface VisualMediaType
        data object ImageOnly : VisualMediaType
        data object ImageAndVideo : VisualMediaType
        data object VideoOnly : VisualMediaType
        data class SingleMimeType(val mime: String) : VisualMediaType
    }
}
