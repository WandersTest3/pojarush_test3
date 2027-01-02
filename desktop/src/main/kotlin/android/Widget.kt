@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.widget

import android.content.Context
import com.wanderstest3.pojarush.desktop.Toasts

/** A few words over the window for a moment. */
class Toast private constructor(private val text: String, private val long: Boolean) {
    fun show() = Toasts.show(text, if (long) 3_500 else 2_000)

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1
        fun makeText(context: Context, text: CharSequence?, length: Int) = Toast(text?.toString().orEmpty(), length == LENGTH_LONG)
        fun makeText(context: Context, id: Int, length: Int) = Toast(context.getString(id), length == LENGTH_LONG)
    }
}
