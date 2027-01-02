package com.wanderstest3.pojarush

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** Opens pictures no bigger than they are shown: a photo picked as an icon takes tens of megabytes in full. */
object Pictures {
    /** By how much a picture [longest] pixels long is divided, in halves, to be still [side] pixels or more. */
    fun sample(longest: Int, side: Int): Int {
        var sample = 1
        while (longest / (sample * 2) >= side) sample *= 2
        return sample
    }

    fun decode(file: File, side: Int): Bitmap? = decode(side) { BitmapFactory.decodeFile(file.absolutePath, it) }

    fun decode(bytes: ByteArray, side: Int): Bitmap? = decode(side) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }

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
