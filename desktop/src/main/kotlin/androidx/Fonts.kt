@file:Suppress("PackageDirectoryMismatch", "unused")

package androidx.compose.ui.text.font

import com.wanderstest3.pojarush.desktop.Names
import com.wanderstest3.pojarush.desktop.Places
import java.io.File

fun Font(file: File, weight: FontWeight = FontWeight.Normal): Font = androidx.compose.ui.text.platform.Font(file, weight)

/** One of the phone's fonts, by its number. */
fun Font(id: Int, weight: FontWeight = FontWeight.Normal): Font =
    Font(File(Places.res, "font").listFiles { f -> f.name.substringBefore('.') == Names.of(id).substringAfter('/') }!!.first(), weight)
