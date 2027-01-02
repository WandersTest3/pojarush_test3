package com.wanderstest3.pojarush.ui

import com.wanderstest3.pojarush.horizon.PackEntry
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.GameFiles
import com.wanderstest3.pojarush.horizon.ModKind
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.KeepAliveService
import com.wanderstest3.pojarush.ModCompileKeepAliveService
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.ModCompiler
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one compile that can run, which outlives the page it was started from. */
object ModCompiles {
    class Request(val name: String, val source: () -> File)

    private val scope = MainScope()
    var asking by mutableStateOf<Request?>(null)
    var running by mutableStateOf<String?>(null)
        private set
    var step by mutableStateOf<ModCompiler.Step?>(null)
        private set
    var detail by mutableStateOf("")
        private set
    var failed by mutableStateOf<Pair<String, String>?>(null)
    var since = 0L
        private set
    /** Counts the mods compiled, for the lists to be read again. */
    var finished by mutableIntStateOf(0)
        private set

    val busy: Boolean get() = running != null

    /** Compiles the package [source] gives, after asking when the compiler is still to be downloaded. */
    fun request(context: Context, name: String, source: () -> File) {
        if (busy) return
        val request = Request(name, source)
        if (ModCompiler.installed) start(context, request) else asking = request
    }

    fun start(context: Context, request: Request) {
        if (busy) return
        val app = context.applicationContext
        asking = null
        failed = null
        step = null
        detail = ""
        running = request.name
        since = SystemClock.elapsedRealtime()
        KeepAliveService.start(app, ModCompileKeepAliveService::class.java)
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    ModCompiler.compile(app, request.source()) { s, d -> scope.launch { step = s; detail = d } }
                }
            }
            KeepAliveService.stop(app, ModCompileKeepAliveService::class.java)
            running = null
            result.onSuccess {
                finished++
                Toast.makeText(app, app.getString(R.string.compile_done, it.name), Toast.LENGTH_LONG).show()
            }.onFailure { e ->
                if (e !is kotlinx.coroutines.CancellationException) {
                    ModCompiler.note(e)
                    failed = request.name to reason(app, e)
                }
            }
        }
    }

    private fun reason(context: Context, e: Throwable): String = when {
        // rustc's own errors: the mod calls something this engine's mod API has otherwise.
        e !is ModCompiler.Refused && "error[E" in e.message.orEmpty() -> context.getString(R.string.compile_other_api) + "\n" + e.message
        e !is ModCompiler.Refused -> e.message ?: e.javaClass.simpleName
        e.why == ModCompiler.Refusal.NO_SOURCE -> context.getString(R.string.compile_no_source)
        e.why == ModCompiler.Refusal.MIXIN -> context.getString(R.string.registry_problem_mixin)
        e.why == ModCompiler.Refusal.BUILD_SCRIPT -> context.getString(R.string.compile_build_script, e.note)
        e.why == ModCompiler.Refusal.DEPENDENCY -> context.getString(R.string.compile_dependency, e.note)
        else -> context.getString(R.string.compile_space, e.note)
    }
}

/** Asks about each mod that was put in the folder as source code (`.hnmod`, or a native `.hmod`), once. */
@Composable
fun NativeModsHost(resumes: Int) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("pojarush_native_mods", android.content.Context.MODE_PRIVATE) }
    var found by remember { mutableStateOf<PackEntry?>(null) }
    fun key(entry: PackEntry) = "${entry.file.name}:${entry.file.length()}"
    LaunchedEffect(resumes, ModCompiles.finished, HorizonManager.version, found == null) {
        if (found != null || ModCompiles.busy) return@LaunchedEffect
        found = withContext(Dispatchers.IO) { runCatching { GameFiles.toCompile().firstOrNull { !prefs.contains(key(it)) } }.getOrNull() }
    }
    val entry = found ?: return
    fun answered() {
        prefs.edit().putBoolean(key(entry), true).apply()
        found = null
    }
    val info = entry.info
    if (info?.kind == ModKind.LEGACY) return NativeModDialog(info, null, ::answered) { entry.file.delete() }
    PojarushAlert(
        onDismissRequest = ::answered,
        title = { Text(entry.file.name) },
        text = { Text(stringResource(R.string.compile_found, entry.name)) },
        confirmButton = {
            TextButton(onClick = {
                answered()
                ModCompiles.request(context, entry.name) { entry.file.copyTo(ModCompiler.packageFile(), overwrite = true) }
            }) { Text(stringResource(R.string.compile_button)) }
        },
        dismissButton = { TextButton(onClick = ::answered) { Text(stringResource(R.string.no)) } },
    )
}

/** Asks before the first compile, which downloads the compiler. */
@Composable
fun CompilerQuestion() {
    val context = LocalContext.current
    val request = ModCompiles.asking ?: return
    PojarushAlert(
        onDismissRequest = { ModCompiles.asking = null },
        title = { Text(stringResource(R.string.compile_first_title)) },
        text = { Text(stringResource(R.string.compile_first_body, ModCompiler.DOWNLOAD_MB, ModCompiler.SPACE_GB)) },
        confirmButton = { TextButton(onClick = { ModCompiles.start(context, request) }) { Text(stringResource(R.string.compile_button)) } },
        dismissButton = { TextButton(onClick = { ModCompiles.asking = null }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** How the compile goes, or why the last one failed. */
@Composable
fun CompilerCard() {
    val context = LocalContext.current
    PojarushCard {
        val running = ModCompiles.running
        if (running != null) {
            Text(stringResource(R.string.compile_running, running), style = MaterialTheme.typography.titleSmall)
            Hint(
                when (ModCompiles.step) {
                    ModCompiler.Step.DOWNLOAD -> stringResource(R.string.compile_step_download, ModCompiles.detail)
                    ModCompiler.Step.UNPACK -> stringResource(R.string.compile_step_unpack, ModCompiles.detail)
                    ModCompiler.Step.SOURCE -> stringResource(R.string.compile_step_unpack, "mod API")
                    ModCompiler.Step.PACKAGES -> stringResource(R.string.compile_step_packages)
                    ModCompiler.Step.BUILD -> stringResource(R.string.compile_step_build, ModCompiles.detail)
                    null -> ""
                }
            )
            // One big crate can take minutes with the same line on the screen: the clock shows it goes on.
            var minutes by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) {
                while (true) {
                    minutes = ((SystemClock.elapsedRealtime() - ModCompiles.since) / 60_000).toInt()
                    delay(5_000)
                }
            }
            Hint("$minutes min")
            BusyBar()
            AreaButton(stringResource(R.string.cancel)) { ModCompiler.cancel() }
            return@PojarushCard
        }
        val (name, reason) = ModCompiles.failed ?: return@PojarushCard
        Text(stringResource(R.string.compile_failed, name), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
        Text(reason, style = MaterialTheme.typography.bodySmall, maxLines = 12, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ModCompiler.log.isFile) AreaButton(stringResource(R.string.compile_copy_log)) {
                val text = runCatching { ModCompiler.log.readText().takeLast(20_000) }.getOrDefault("")
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("build.log", text))
            }
            AreaButton(stringResource(R.string.cancel)) { ModCompiles.failed = null }
        }
    }
}
