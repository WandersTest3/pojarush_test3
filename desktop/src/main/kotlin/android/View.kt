@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.view

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import com.wanderstest3.pojarush.desktop.System as Pc

/** What is on the screen in a part of the launcher's window. */
object PixelCopy {
    const val SUCCESS = 0
    private const val FAILED = 1

    fun request(window: Any, area: Rect, into: Bitmap, answer: (Int) -> Unit, handler: Handler) {
        val done = runCatching {
            val content = (Pc.frame as javax.swing.JFrame).contentPane
            val at = content.locationOnScreen
            val scale = content.graphicsConfiguration.defaultTransform.scaleX
            fun real(n: Int) = (n / scale).toInt()
            val taken = java.awt.Robot().createScreenCapture(java.awt.Rectangle(at.x + real(area.left), at.y + real(area.top), real(area.width()).coerceAtLeast(1), real(area.height()).coerceAtLeast(1)))
            for (y in 0 until into.height) for (x in 0 until into.width) into.setPixel(x, y, taken.getRGB(x * taken.width / into.width, y * taken.height / into.height) or 0xFF000000.toInt())
        }.isSuccess
        handler.post { answer(if (done) SUCCESS else FAILED) }
    }
}
