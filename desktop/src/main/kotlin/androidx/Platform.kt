@file:Suppress("PackageDirectoryMismatch", "unused")

package androidx.compose.ui.platform

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.wanderstest3.pojarush.desktop.System as Pc

val LocalContext = staticCompositionLocalOf<Context> { Pc.window }

class Configuration(val screenWidthDp: Int, val screenHeightDp: Int)

val LocalConfiguration = staticCompositionLocalOf { Configuration(1120, 560) }
