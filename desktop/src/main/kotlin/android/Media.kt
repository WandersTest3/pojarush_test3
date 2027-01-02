@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.media

import java.io.InputStream

/** A PC's pictures are the right way up already. */
class ExifInterface(input: InputStream) {
    fun getAttributeInt(name: String, otherwise: Int) = otherwise

    companion object {
        const val TAG_ORIENTATION = "Orientation"
        const val ORIENTATION_NORMAL = 1
        const val ORIENTATION_ROTATE_90 = 6
        const val ORIENTATION_ROTATE_180 = 3
        const val ORIENTATION_ROTATE_270 = 8
    }
}
