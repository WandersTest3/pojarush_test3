package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.PojarushApp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.Games
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.javaedition.Content
import com.wanderstest3.pojarush.javaedition.JavaLaunch
import com.wanderstest3.pojarush.javaedition.JavaLink
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Resource packs and shaders for the game that is open, in its floating menu. */
@Composable
fun InGameDownloads(settings: com.wanderstest3.pojarush.controls.ControlSettings, onLayout: () -> Unit) {
    var controls by rememberSaveable { mutableStateOf(false) }
    if (controls) return Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AreaButton(stringResource(R.string.ingame_packs)) { controls = false }
        HudCatalog(Modifier.weight(1f)) {
            settings.layout = it
            onLayout()
        }
    }
    val target by produceState<Target?>(null) {
        value = withContext(Dispatchers.IO) { if (PojarushApp.process == "falcon") Target() else if (Games.link is JavaLink) JavaLaunch.last()?.let { Target(java = it) } else Target(rust = HorizonManager.version) }
    }
    val where = target ?: return LoadingRow()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val catalogs = remember(where) { listOf(Content.RESOURCE, Content.SHADER).map { ProjectCatalog(it, rust = where.rust != null, only = where) } }
    val catalog = catalogs[tab]
    val list = rememberLazyListState()
    val context = LocalContext.current
    val work by Work.state.collectAsStateWithLifecycle()
    LaunchedEffect(work) {
        if (work is Work.State.Done) {
            android.widget.Toast.makeText(context, context.getString(R.string.ingame_packs_hint), android.widget.Toast.LENGTH_LONG).show()
            Work.seen()
        }
    }
    LaunchedEffect(tab, catalog.page, catalog.query) { list.scrollToItem(0) }
    catalog.chosen?.let { ProjectDialog(it, catalog) { catalog.chosen = null } }
    catalog.open?.let {
        ModrinthPage(it, catalog)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = columnsFor(maxWidth)
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 60.dp)) {
            item(key = "tabs") {
                PojarushCard {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        catalogs.forEachIndexed { i, c -> FilterChip(selected = tab == i, onClick = { tab = i }, label = { OneLine(stringResource(c.content.title)) }) }
                        FilterChip(selected = false, onClick = { controls = true }, label = { OneLine(stringResource(R.string.nav_controls)) })
                        Text("Minecraft ${where.game}", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleSmall, color = AccentText)
                    }
                    ProjectControls(catalog)
                }
            }
            item(key = "work") { WorkCard() }
            projects(catalog, columns)
            item(key = "hint") { Hint(stringResource(R.string.ingame_packs_hint)) }
        }
        ToTopButton(list, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}
