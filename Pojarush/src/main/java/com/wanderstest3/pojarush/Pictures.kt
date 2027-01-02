package com.wanderstest3.pojarush

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import java.io.File

/** Opens pictures no bigger than they are shown: a photo picked as an icon takes tens of megabytes in full. */
object Pictures {
    /** Starts or stops a picture that moves. Before Android 9 there are none, nor the class they have. */
    fun move(picture: android.graphics.drawable.Drawable?, on: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P || picture == null) return
        (picture as? android.graphics.drawable.AnimatedImageDrawable)?.run {
            if (!on) return stop()
            repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
            start()
        }
    }

    /** By how much a picture [longest] pixels long is divided, in halves, to be still [side] pixels or more. */
    fun sample(longest: Int, side: Int): Int {
        var sample = 1
        while (longest / (sample * 2) >= side) sample *= 2
        return sample
    }

    fun decode(file: File, side: Int): Bitmap? = decode(side) { BitmapFactory.decodeFile(file.absolutePath, it) }

    fun decode(bytes: ByteArray, side: Int): Bitmap? = decode(side) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }

    /** The longest side a phone draws a picture with. */
    private const val LARGEST = 4096

    /** The whole picture, which moves if it is one that does. */
    fun whole(file: File): Drawable? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return decode(file, LARGEST)?.let { BitmapDrawable(Resources.getSystem(), it) }
        return ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > LARGEST) decoder.setTargetSize((info.size.width.toLong() * LARGEST / longest).toInt().coerceAtLeast(1), (info.size.height.toLong() * LARGEST / longest).toInt().coerceAtLeast(1))
        }
    }

    /** The picture's own width and height, without opening it. */
    fun size(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
    }

    private fun decode(side: Int, open: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(options)
        options.inSampleSize = sample(maxOf(options.outWidth, options.outHeight), side)
        options.inJustDecodeBounds = false
        return open(options)
    }
}
