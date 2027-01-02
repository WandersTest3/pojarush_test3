@file:Suppress("PackageDirectoryMismatch", "unused")

package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import com.wanderstest3.pojarush.desktop.Drawables

@Composable
fun stringResource(id: Int): String = LocalContext.current.getString(id)

@Composable
fun stringResource(id: Int, vararg values: Any): String = LocalContext.current.getString(id, *values)

/** One of the phone's pictures, drawn or painted. */
@Composable
fun painterResource(id: Int): Painter {
    val density = LocalDensity.current
    return when (val one = remember(id, density) { Drawables.of(id, density) }) {
        is ImageVector -> rememberVectorPainter(one)
        else -> remember(one) { BitmapPainter(one as androidx.compose.ui.graphics.ImageBitmap) }
    }
}

@Composable
fun androidx.compose.ui.graphics.ImageBitmap.Companion.imageResource(id: Int): androidx.compose.ui.graphics.ImageBitmap {
    val density = LocalDensity.current
    return remember(id) { Drawables.of(id, density) as androidx.compose.ui.graphics.ImageBitmap }
}
