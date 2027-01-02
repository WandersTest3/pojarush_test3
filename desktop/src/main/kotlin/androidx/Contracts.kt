@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package androidx.activity.result.contract

import android.net.Uri
import com.wanderstest3.pojarush.desktop.Files

abstract class ActivityResultContract<I, O> {
    internal abstract fun ask(input: I, answer: (O) -> Unit)
}

/** What a phone asks its own windows for, asked with the PC's. */
object ActivityResultContracts {
    class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override fun ask(input: Array<String>, answer: (Uri?) -> Unit) = Files.open(input.toList(), false) { answer(it.firstOrNull()) }
    }

    class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>>() {
        override fun ask(input: Array<String>, answer: (List<Uri>) -> Unit) = Files.open(input.toList(), true, answer)
    }

    class GetContent : ActivityResultContract<String, Uri?>() {
        override fun ask(input: String, answer: (Uri?) -> Unit) = Files.open(listOf(input), false) { answer(it.firstOrNull()) }
    }

    class CreateDocument(private val type: String) : ActivityResultContract<String, Uri?>() {
        override fun ask(input: String, answer: (Uri?) -> Unit) = Files.save(input, answer)
    }

    class PickVisualMedia : ActivityResultContract<androidx.activity.result.PickVisualMediaRequest, Uri?>() {
        override fun ask(input: androidx.activity.result.PickVisualMediaRequest, answer: (Uri?) -> Unit) = Files.open(listOf("image/*", "video/*"), false) { answer(it.firstOrNull()) }

        sealed interface VisualMediaType
        data object ImageOnly : VisualMediaType
        data object VideoOnly : VisualMediaType
        data object ImageAndVideo : VisualMediaType
    }

    class PickMultipleVisualMedia(private val most: Int = 10) : ActivityResultContract<androidx.activity.result.PickVisualMediaRequest, List<Uri>>() {
        override fun ask(input: androidx.activity.result.PickVisualMediaRequest, answer: (List<Uri>) -> Unit) = Files.open(listOf("image/*", "video/*"), true) { answer(it.take(most)) }
    }
}
