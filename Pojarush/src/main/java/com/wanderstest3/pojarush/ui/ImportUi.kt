package com.wanderstest3.pojarush.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.PackKind
import com.wanderstest3.pojarush.javaedition.Imports
import com.wanderstest3.pojarush.javaedition.Content
import com.wanderstest3.pojarush.javaedition.ModCheck
import com.wanderstest3.pojarush.javaedition.ModFiles
import com.wanderstest3.pojarush.javaedition.Versions
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Imports.What.label: Int
    get() = when (this) {
        Imports.What.RUST_MOD, Imports.What.JAVA_MOD -> R.string.import_mod
        Imports.What.LOADER -> R.string.import_loader
        Imports.What.OPTIFINE -> R.string.import_loader
        Imports.What.MODPACK -> R.string.import_modpack
        Imports.What.VERSION -> R.string.import_version
        Imports.What.RESOURCE -> R.string.import_resource
        Imports.What.SHADER -> R.string.import_shader
        Imports.What.WORLD -> R.string.import_world
        Imports.What.DATAPACK -> R.string.import_datapack
        Imports.What.LAYOUT -> R.string.import_layout
        Imports.What.SKIN -> R.string.import_skin
        Imports.What.MUSIC -> R.string.import_music
        Imports.What.BEDROCK -> R.string.import_bedrock
        Imports.What.UNKNOWN -> R.string.import_unknown
    }

/** Takes any file: a mod, a pack, a world, a modpack, a loader's installer, a layout, a skin or music.
 * On the Rust game's page of [rust], what that page keeps goes in without a question, [direct]; on a
 * version's list of [kind], so does what the list is of, in [into]. */
@Composable
fun ImportAnything(rust: PackKind? = null, direct: suspend (Uri) -> Unit = {}, into: Imports.Place? = null, kind: Content? = null, onDone: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waiting by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var item by remember { mutableStateOf<Imports.Item?>(null) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val imported = stringResource(R.string.registry_installed_toast, "%s")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { waiting = it }
    LaunchedEffect(waiting, item) {
        if (item != null) return@LaunchedEffect
        val next = waiting.firstOrNull() ?: return@LaunchedEffect
        runCatching {
            val it = withContext(Dispatchers.IO) { Imports.read(context, next) }
            val here = when (it.what) {
                Imports.What.RUST_MOD -> rust == PackKind.MOD
                Imports.What.RESOURCE -> rust == PackKind.RESOURCE
                Imports.What.SHADER -> rust == PackKind.SHADER
                Imports.What.UNKNOWN -> rust != null
                else -> false
            }
            val listed = into != null && when (it.what) {
                Imports.What.WORLD -> kind == Content.WORLD
                Imports.What.RESOURCE -> kind == Content.RESOURCE
                Imports.What.SHADER -> kind == Content.SHADER
                Imports.What.JAVA_MOD -> kind == Content.MOD && into.version != null && ModCheck.fits(ModFiles.read(it.file), into.version)
                else -> false
            }
            if (listed) {
                val name = withContext(Dispatchers.IO) { Imports.put(context, it, into) }
                it.file.delete()
                Toast.makeText(context, imported.replace("%s", name), Toast.LENGTH_SHORT).show()
                onDone()
                waiting = waiting.drop(1)
            } else if (here) {
                it.file.delete()
                direct(next)
                waiting = waiting.drop(1)
            } else item = it
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show()
            waiting = waiting.drop(1)
        }
    }
    AreaButton(stringResource(if (rust != null || into != null) R.string.mods_import else R.string.import_any)) { picker.launch(arrayOf("*/*")) }
    item?.let { one ->
        ImportDialog(one) {
            item = null
            waiting = waiting.drop(1)
            scope.launch {
                Versions.refresh(context)
                onDone()
            }
        }
    }
}

@Composable
private fun ImportDialog(item: Imports.Item, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val places = remember(item) { Imports.places(item.what, Areas.java) }
    var place by remember(item) { mutableStateOf(places.firstOrNull()) }
    var world by remember(item) { mutableStateOf("") }
    var busy by remember(item) { mutableStateOf(false) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    val imported = stringResource(R.string.registry_installed_toast, "%s")
    val known = item.what != Imports.What.UNKNOWN && item.what != Imports.What.BEDROCK
    // Downloads of their own: they go on with the launcher's other work.
    val long = item.what in setOf(Imports.What.MODPACK, Imports.What.LOADER, Imports.What.OPTIFINE, Imports.What.VERSION)
    val worlds = remember(place) { if (item.what == Imports.What.DATAPACK) place?.let(Imports::worlds).orEmpty() else emptyList() }
    val mod = remember(item) { if (item.what == Imports.What.JAVA_MOD) ModFiles.read(item.file) else null }
    val lacksPlace = (item.what == Imports.What.JAVA_MOD && places.isEmpty()) || (item.what == Imports.What.DATAPACK && world.isEmpty())
    PojarushAlert(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text(item.name) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item { Text(stringResource(item.what.label), color = if (known) AccentText else MaterialTheme.colorScheme.error) }
                if (item.what == Imports.What.JAVA_MOD && places.isEmpty()) item { Text(stringResource(R.string.java_for_none), color = MaterialTheme.colorScheme.error) }
                if (places.isNotEmpty()) item { Text(stringResource(R.string.import_where), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp)) }
                items(places, key = { it.id + (it.version == null) }) { one ->
                    val wrong = mod != null && one.version != null && !ModCheck.fits(mod, one.version)
                    ChoiceRow(
                        place == one, one.version?.id ?: "Rust · Minecraft ${com.wanderstest3.pojarush.horizon.HorizonManager.VERSION}",
                        if (wrong) stringResource(R.string.import_wrong, mod!!.loaders.joinToString(", ") { it.title }) else one.version?.label.orEmpty(),
                        icon = one.version?.let { v -> { VersionIcon(v, 28) } },
                    ) {
                        place = one
                        world = ""
                    }
                }
                if (item.what == Imports.What.DATAPACK) {
                    item { Text(stringResource(R.string.java_worlds), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp)) }
                    if (worlds.isEmpty()) item { Hint(stringResource(R.string.registry_empty)) }
                    items(worlds, key = { "world:$it" }) { name -> ChoiceRow(world == name, name, "") { world = name } }
                }
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (busy) item { LinearProgressIndicator() }
            }
        },
        confirmButton = {
            if (known) TextButton(enabled = !busy && !lacksPlace && !(long && Work.busy), onClick = {
                if (long) {
                    Work.start(context, item.name, then = {
                        Versions.refresh(context)
                        Imports.clear()
                    }) {
                        val id = Imports.put(context, item, place)
                        withContext(Dispatchers.Main) {
                            Versions.refresh(context)
                            Versions.select(context, id)
                            Work.ready = id
                        }
                    }
                    onDone()
                    return@TextButton
                }
                busy = true
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { Imports.put(context, item, place, world) } }.onSuccess {
                        Toast.makeText(context, imported.replace("%s", it), Toast.LENGTH_SHORT).show()
                        item.file.delete()
                        onDone()
                    }.onFailure {
                        error = if (it is com.wanderstest3.pojarush.horizon.NeedsCompiling) context.getString(R.string.native_import_body, it.info.name) else it.message ?: it.javaClass.simpleName
                        busy = false
                    }
                }
            }) { Text(stringResource(R.string.mods_import)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDone) { Text(stringResource(if (known) R.string.cancel else R.string.ok)) } },
    )
}
