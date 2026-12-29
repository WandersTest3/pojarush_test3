package com.wanderstest3.pojarush.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.wanderstest3.pojarush.Messages
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Looks for messages while the launcher is on the screen, and opens the conversation on a new one. */
@Composable
fun MessageHost(open: Boolean, onOpen: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        Messages.load(context)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                withContext(Dispatchers.IO) { runCatching { Messages.refresh(context) } }
                delay(60_000)
            }
        }
    }
    val fresh = Messages.unread.isNotEmpty()
    LaunchedEffect(fresh) { if (fresh) onOpen() }
    if (open) MessagesDialog(onClose)
}

@Composable
private fun MessagesDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var logs by rememberSaveable { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val messages = Messages.all
    val scroll = rememberScrollState()
    LaunchedEffect(messages.size) { scroll.animateScrollTo(scroll.maxValue) }
    fun close() {
        Messages.markRead(context)
        onClose()
    }
    PojarushAlert(
        onDismissRequest = { if (!sending) close() },
        title = { Text(stringResource(R.string.messages_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (messages.isEmpty()) Hint(stringResource(R.string.messages_none))
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    messages.forEach { Bubble(it) }
                }
                if (messages.any { !it.mine && it.thread != "0" }) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.take(Messages.MAX_TEXT) },
                        enabled = !sending,
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4,
                        label = { Text(stringResource(R.string.messages_answer)) },
                    )
                    SettingSwitch(stringResource(R.string.messages_logs), logs) { logs = it }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            val last = messages.lastOrNull { !it.mine && it.thread != "0" }
            if (last != null) Button(
                enabled = !sending && text.isNotBlank(),
                onClick = {
                    sending = true
                    error = null
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val file = if (logs) runCatching { HorizonManager.collectLogs(context, "message-logs.zip") }.getOrNull() else null
                                Messages.reply(context, last, text, file)
                            }
                        }.onSuccess { text = "" }.onFailure { error = it.message ?: it.toString() }
                        sending = false
                    }
                },
            ) { Text(stringResource(if (sending) R.string.messages_sending else R.string.messages_send)) }
        },
        dismissButton = { TextButton(enabled = !sending, onClick = ::close) { Text(stringResource(R.string.donation_close)) } },
    )
}

@Composable
private fun Bubble(message: Messages.Message) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 420.dp).clip(shape)
                .background(if (message.mine) Color.White.copy(alpha = 0.10f) else UiPrefs.accent.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                stringResource(if (message.mine) R.string.messages_you else R.string.messages_team),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = AccentText,
            )
            Text(message.text, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(
                DateUtils.formatDateTime(context, message.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME),
                style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f),
            )
        }
    }
}
