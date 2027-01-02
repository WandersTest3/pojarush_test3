@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package androidx.activity.compose

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.wanderstest3.pojarush.desktop.Back

/** Escape does on a PC what the back gesture does on a phone. */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val now by rememberUpdatedState(onBack)
    DisposableEffect(enabled) {
        val step = { now() }
        if (enabled) Back.steps += step
        onDispose { Back.steps -= step }
    }
}

class ManagedActivityResultLauncher<I, O> internal constructor(private val contract: ActivityResultContract<I, O>, private val answer: () -> (O) -> Unit) {
    fun launch(input: I) = contract.ask(input) { answer()(it) }
}

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): ManagedActivityResultLauncher<I, O> {
    val now by rememberUpdatedState(onResult)
    return remember { ManagedActivityResultLauncher(contract) { now } }
}
