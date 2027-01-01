package com.wanderstest3.pojarush.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wanderstest3.pojarush.LauncherId
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.Reports
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.RustVersion
import com.wanderstest3.pojarush.javaedition.BlockIcons
import com.wanderstest3.pojarush.javaedition.InstalledVersion
import com.wanderstest3.pojarush.javaedition.Versions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What a report is about: one of the Rust versions, one of Java's, or the launcher as a whole. */
data class ReportAbout(val rust: RustVersion? = null, val java: InstalledVersion? = null) {
    val kind: Reports.Kind get() = if (rust != null) Reports.Kind.RUST else if (java != null) Reports.Kind.JAVA else Reports.Kind.GENERAL
    val text: String get() = rust?.let { "Rust · Minecraft ${it.game}" } ?: java?.let { "Java · ${it.id}" + if (it.label == it.id) "" else " (${it.label})" } ?: "General"
}

/** The page to report a problem or send a suggestion. It is about the version Play opens, or after a crash, [crashed]. */
@Composable
fun ReportPage(java: Boolean, crashed: ReportAbout?, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    val photos = remember { mutableStateListOf<Uri>() }
    val videos = remember { mutableStateListOf<Pair<Uri, Long>>() }
    var rejected by remember { mutableStateOf<List<Long>>(emptyList()) }
    var logs by remember { mutableStateOf<File?>(null) }
    var logsError by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var error by remember { mutableStateOf<String?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<Reports.Outcome?>(null) }
    var suggesting by rememberSaveable { mutableStateOf(false) }
    val inJava = crashed?.let { it.java != null } ?: java
    var about by remember { mutableStateOf(crashed ?: if (java) Versions.selected?.let { ReportAbout(java = it) } else ReportAbout(rust = HorizonManager.version)) }
    var picking by remember { mutableStateOf(false) }
    val kind = if (suggesting) Reports.Kind.SUGGESTION else about?.kind
    var limited by remember { mutableStateOf(0) }
    val allowance = remember(kind, limited) { kind?.let { Reports.allowance(context, it) } }
    var understood by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = !sending) { onClose() }

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { Versions.refresh(context) } } }
    LaunchedEffect(about) {
        val of = about ?: return@LaunchedEffect
        logs = null
        logsError = null
        runCatching {
            withContext(Dispatchers.IO) {
                when (of.kind) {
                    Reports.Kind.RUST -> HorizonManager.collectLogs(context, "report-logs.zip", HorizonManager.LogsOf.RUST)
                    Reports.Kind.JAVA -> HorizonManager.collectLogs(context, "report-logs.zip", HorizonManager.LogsOf.JAVA, of.java)
                    else -> HorizonManager.collectLogs(context, "report-logs.zip")
                }
            }
        }.onSuccess { logs = it }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            logsError = it.message ?: it.toString()
        }
    }
    if (picking) AboutDialog(inJava, about, onDismiss = { picking = false }) {
        about = it
        picking = false
    }

    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(Reports.MAX_PHOTOS)) { uris ->
        uris.filter { it !in photos }.take(Reports.MAX_PHOTOS - photos.size).forEach { photos += it }
    }
    val pickVideos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(Reports.MAX_VIDEOS)) { uris ->
        scope.launch {
            val fresh = uris.filter { u -> videos.none { it.first == u } }.take(Reports.MAX_VIDEOS - videos.size)
            val sized = withContext(Dispatchers.IO) { fresh.map { it to Reports.measure(context, it) } }
            val (fit, tooBig) = sized.partition { it.second in 1..Reports.MAX_VIDEO_BYTES }
            videos += fit
            rejected = tooBig.map { it.second }
        }
    }
    val textOk = text.trim().length >= Reports.MIN_TEXT

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !sending, onClick = onClose) { Text("‹ " + stringResource(R.string.donation_back)) }
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.report_button), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }

        val done = outcome
        if (done != null) {
            PojarushCard {
                CardTitle(stringResource(if (suggesting) R.string.suggest_sent else R.string.report_sent_title))
                if (!suggesting) Text(stringResource(R.string.report_sent_body), style = MaterialTheme.typography.bodyMedium)
                if (!suggesting) Text(stringResource(R.string.report_sent_wait), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = WarningColor)
                if (done.videosSkipped > 0) Text(stringResource(R.string.report_video_skipped), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Button(onClick = onClose) { Text(stringResource(R.string.donation_close)) }
            }
            return@Column
        }

        val glass = RoundedCornerShape(16.dp)
        Row(
            Modifier.fillMaxWidth().liquidGlass(glass, selected = suggesting).clip(glass).clickable(enabled = !sending) { suggesting = !suggesting }.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("💡", fontSize = 26.sp)
            Text(stringResource(R.string.suggest_only), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            androidx.compose.material3.Switch(checked = suggesting, enabled = !sending, onCheckedChange = { suggesting = it })
        }
        if (!suggesting) PojarushCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardTitle(stringResource(R.string.report_about))
                AreaButton(about?.let { aboutName(it) } ?: stringResource(R.string.report_choose), Modifier.weight(1f, fill = false), enabled = !sending) { picking = true }
            }
        }
        if (kind == null) return@Column

        if (allowance?.left == 0) {
            WarningCard(
                stringResource(R.string.report_limit_title, kind.perDay),
                stringResource(
                    if (suggesting) R.string.suggest_limit else R.string.report_limit_body,
                    android.text.format.DateUtils.formatDateTime(
                        context,
                        allowance.next,
                        android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME,
                    ),
                ),
            )
            return@Column
        }

        val left = allowance?.left ?: 0
        if (suggesting) PojarushCard { Text(stringResource(R.string.suggest_no_logs), style = MaterialTheme.typography.bodyMedium, color = WarningColor) }
        if (!suggesting) WarningCard(stringResource(R.string.report_notice_title), stringResource(R.string.report_notice_body, kind.perDay)) {
            if (left <= kind.perDay) Text(stringResource(R.string.report_left, left, kind.perDay), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }

        PojarushCard {
            if (!suggesting) Text(stringResource(R.string.report_instructions), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(Reports.MAX_TEXT) },
                enabled = !sending,
                modifier = Modifier.fillMaxWidth(),
                minLines = 5,
                maxLines = 12,
                label = { Text(stringResource(if (suggesting) R.string.suggest_label else R.string.report_text_label)) },
                supportingText = { Text("${text.length}/${Reports.MAX_TEXT}") },
            )
            if (suggesting) {
                if (left <= kind.perDay) Hint("$left/${kind.perDay}")
            } else when {
                logs != null -> Hint("📎 " + stringResource(R.string.report_logs_ready, formatBytes(logs?.length() ?: 0L)))
                logsError != null -> Text(stringResource(R.string.report_logs_failed, logsError.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else -> Hint(stringResource(R.string.report_logs_collecting))
            }
            Hint(stringResource(R.string.report_id, LauncherId.get(context)))
        }

        if (!suggesting) PojarushCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CardTitle(stringResource(R.string.report_photos, photos.size, Reports.MAX_PHOTOS))
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    enabled = !sending && photos.size < Reports.MAX_PHOTOS,
                    onClick = { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                ) { Text(stringResource(R.string.report_add_photos)) }
            }
            if (photos.isNotEmpty()) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    photos.toList().forEach { uri ->
                        Thumbnail(uri, enabled = !sending) { photos.remove(uri) }
                    }
                }
            }
        }

        if (!suggesting) PojarushCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CardTitle(stringResource(R.string.report_video, videos.size, Reports.MAX_VIDEOS))
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    enabled = !sending && videos.size < Reports.MAX_VIDEOS,
                    onClick = { pickVideos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
                ) { Text(stringResource(R.string.report_add_video)) }
            }
            Hint(stringResource(R.string.report_video_limit, formatBytes(Reports.MAX_VIDEO_BYTES)))
            videos.toList().forEachIndexed { i, (uri, size) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1} · " + formatBytes(size), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (!sending) IconAction(R.drawable.ic_px_trash, stringResource(R.string.cancel)) { videos.removeAll { it.first == uri } }
                }
            }
        }
        if (rejected.isNotEmpty()) {
            com.wanderstest3.pojarush.ui.PojarushAlert(
                onDismissRequest = { rejected = emptyList() },
                title = { Text(stringResource(R.string.report_video_too_big_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.report_video_too_big,
                            rejected.joinToString(", ") { if (it > 0) formatBytes(it) else "?" },
                            formatBytes(Reports.MAX_VIDEO_BYTES),
                        )
                    )
                },
                confirmButton = { TextButton(onClick = { rejected = emptyList() }) { Text(stringResource(R.string.ok)) } },
            )
        }

        if (sending) {
            val (sent, total) = progress
            Text(stringResource(R.string.report_sending, (sent + 1).coerceAtMost(total.coerceAtLeast(1)), total.coerceAtLeast(1)), style = MaterialTheme.typography.bodySmall)
            ProgressBar(if (total > 0) sent / total.toFloat() else 0f)
        }
        error?.let { Text(stringResource(R.string.report_failed, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (unavailable) {
            Text(stringResource(R.string.report_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = {
                scope.launch(Dispatchers.IO) {
                    runCatching { HorizonManager.shareLogs(context) }.onFailure { e ->
                        withContext(Dispatchers.Main) { Toast.makeText(context, e.message ?: e.toString(), Toast.LENGTH_LONG).show() }
                    }
                }
            }) { Text(stringResource(R.string.share_logs)) }
        }
        if (!suggesting) Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !sending) { understood = !understood },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Checkbox(checked = understood, enabled = !sending, onCheckedChange = { understood = it })
            Text(stringResource(R.string.report_notice_ok), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        if (!textOk && text.isNotEmpty()) Hint(stringResource(R.string.report_too_short, Reports.MIN_TEXT))
        Button(
            enabled = !sending && textOk && (suggesting || understood && (logs != null || logsError != null)),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                sending = true
                error = null
                unavailable = false
                val chosen = if (suggesting) emptyList() else photos.toList()
                val clips = if (suggesting) emptyList() else videos.map { it.first }
                val attached = logs.takeIf { !suggesting }
                val of = if (suggesting) "" else about?.text.orEmpty()
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            Reports.send(context, kind, of, text.trim(), attached, chosen, clips) { sent, total ->
                                scope.launch(Dispatchers.Main) { progress = sent to total }
                            }
                        }
                    }.onSuccess { outcome = it }
                        .onFailure { e ->
                            when (e) {
                                is Reports.Unavailable -> unavailable = true
                                is Reports.DailyLimit -> limited++
                                else -> error = e.message ?: e.toString()
                            }
                        }
                    sending = false
                }
            }
        ) { Text(stringResource(if (suggesting) R.string.suggest_send else R.string.report_send), fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun aboutName(about: ReportAbout): String = when (about.kind) {
    Reports.Kind.RUST -> "Rust · Minecraft ${about.rust?.game}"
    Reports.Kind.JAVA -> "Java · ${about.java?.id}"
    else -> stringResource(R.string.report_general)
}

/** Which version of the area the player is in the problem is in, or none of them. */
@Composable
private fun AboutDialog(java: Boolean, chosen: ReportAbout?, onDismiss: () -> Unit, onPick: (ReportAbout) -> Unit) {
    val versions = if (java) Versions.all.map { ReportAbout(java = it) } else RustVersion.entries.map { ReportAbout(rust = it) }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.report_choose)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ChoiceRow(chosen?.kind == Reports.Kind.GENERAL, stringResource(R.string.report_general), stringResource(R.string.report_general_desc)) { onPick(ReportAbout()) }
                versions.forEach { one ->
                    ChoiceRow(
                        chosen != null && chosen.rust == one.rust && chosen.java?.id == one.java?.id, one.java?.id ?: "Minecraft ${one.rust?.game}", one.java?.let { "Java · ${it.label}" } ?: "Rust",
                        icon = { one.java?.let { VersionIcon(it, 28) } ?: BlockIcon(BlockIcons.of(one.rust!!.game), 28, "Minecraft") },
                    ) { onPick(one) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private val WarningColor = Color(0xFFFF5252)

@Composable
private fun WarningCard(title: String, body: String, more: @Composable () -> Unit = {}) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(Color(0xFF3A0B0F).copy(alpha = 0.92f))
            .border(2.dp, WarningColor, shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("⚠ $title", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = WarningColor)
        Text(body, style = MaterialTheme.typography.bodyLarge, color = Color.White)
        more()
    }
}

@Composable
private fun Thumbnail(uri: Uri, enabled: Boolean, onRemove: () -> Unit) {
    val context = LocalContext.current
    var image by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri) {
        image = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 240) sample *= 2
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier = Modifier.size(96.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f))) {
        image?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable(enabled = enabled, onClick = onRemove),
            contentAlignment = Alignment.Center
        ) { androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_px_close), contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp)) }
    }
}
