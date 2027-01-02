// What the shared pages show that has no place on a PC.
package com.wanderstest3.pojarush.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.io.File

object ModCompiles {
    const val busy = false
    const val finished = 0
    val failed: Pair<String, String>? = null
    fun request(context: Context, name: String, source: () -> File) {}
}

@Composable
fun CompilerCard() {}

@Composable
fun CompilerQuestion() {}

@Composable
fun NativeModsHost(resumes: Int) {}

@Composable
fun GoogleHost() {}

@Composable
fun GoogleRow() {}

enum class Spot { Accounts, NavControls, NavMouse, NavPacks, PackKinds, PackShaders, PackCatalog, NavGraphics, NavMusic, NavInterface, NavOthers, NavHome, Report, Play }

/** The guided tour teaches what a finger does. */
object Tutorial {
    const val active = false
    const val again = false
    val page: Spot? = null
    fun restart(context: Context) {}
}

fun Modifier.tutorialSpot(spot: Spot, skipped: (() -> Unit)? = null): Modifier = this

@Composable
fun TutorialOverlay() {}
