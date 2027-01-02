package com.wanderstest3.pojarush.ui

import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.compose.ui.graphics.nativeCanvas

/** The launcher's font for what Android draws without Compose. */
fun launcherTypeface(context: Context): android.graphics.Typeface? {
    val settings = com.wanderstest3.pojarush.controls.ControlSettings(context)
    return when (settings.fontMode) {
        "custom" -> java.io.File(settings.customFont).takeIf { settings.customFont.isNotEmpty() && it.isFile }
            ?.let { runCatching { android.graphics.Typeface.Builder(it).build() }.getOrNull() }
        "minecraft" -> if (!hasPixelLetters()) null else runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.wanderstest3.pojarush.R.font.monocraft) }.getOrNull()
        else -> null
    }
}

fun screenSize(context: Context): Pair<Int, Int> {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
    } else {
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        m.widthPixels to m.heightPixels
    }
    return maxOf(w, h) to minOf(w, h)
}

/** Android's own canvas under Compose's. */
internal val androidx.compose.ui.graphics.Canvas.android: android.graphics.Canvas get() = nativeCanvas
