package com.wanderstest3.pojarush.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.PojarushApp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.javaedition.JavaLaunch
import com.wanderstest3.pojarush.multiplayer.Terracotta
import java.io.File

private fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Terracotta", text))
    Toast.makeText(context, R.string.multiplayer_copied, Toast.LENGTH_SHORT).show()
}

/** The floating menu's page to play with friends: a room for the world that is open, which only Minecraft Java opens, or
 * the code of somebody's. */
@Composable
fun MultiplayerPage() {
    val context = LocalContext.current
    val hosts = PojarushApp.process == "java"
    val log = remember { if (hosts) JavaLaunch.last()?.let { File(it.gameDir, "logs/pojarush.log") } else null }
    val state by Terracotta.state.collectAsStateWithLifecycle()
    var code by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    val player = Accounts.profile.value?.name ?: "Player"
    val leave = @Composable { AreaButton(stringResource(R.string.multiplayer_leave)) { Terracotta.leave() } }
    when (val now = state) {
        Terracotta.State.Off, is Terracotta.State.Failed -> {
            if (now is Terracotta.State.Failed) PojarushCard { Text(stringResource(R.string.multiplayer_failed, now.reason), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (hosts) PojarushCard {
                CardTitle(stringResource(R.string.multiplayer_host))
                Hint(stringResource(R.string.multiplayer_host_desc))
                AreaButton(stringResource(R.string.multiplayer_host_button)) { Terracotta.host(context, player, log) }
            }
            PojarushCard {
                CardTitle(stringResource(R.string.multiplayer_join))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(code, { code = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("U/XXXX-XXXX-XXXX-XXXX") })
                    AreaButton(stringResource(R.string.multiplayer_join_button)) {
                        val room = Terracotta.roomIn(code)
                        if (room == null) Toast.makeText(context, R.string.multiplayer_bad_code, Toast.LENGTH_LONG).show() else Terracotta.join(context, room, player)
                    }
                }
                Hint(stringResource(R.string.multiplayer_join_desc))
            }
        }
        is Terracotta.State.Downloading -> PojarushCard {
            Text(stringResource(R.string.multiplayer_downloading, (now.part * 100).toInt()))
            leave()
        }
        is Terracotta.State.Opening -> PojarushCard {
            CardTitle(stringResource(R.string.multiplayer_host))
            Text(stringResource(if (now.port == 0) R.string.multiplayer_open_lan else R.string.multiplayer_connecting), style = MaterialTheme.typography.bodyMedium)
            if (now.port == 0) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(R.string.multiplayer_port)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                AreaButton(stringResource(R.string.multiplayer_join_button)) { port.toIntOrNull()?.takeIf { it in 1..65535 }?.let(Terracotta::at) }
            }
            leave()
        }
        Terracotta.State.Joining -> PojarushCard {
            Text(stringResource(R.string.multiplayer_connecting))
            leave()
        }
        is Terracotta.State.Hosting -> PojarushCard {
            CardTitle(stringResource(R.string.multiplayer_room))
            Text(now.room, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AccentText)
            Hint(stringResource(R.string.multiplayer_room_desc))
            if (now.players.isNotEmpty()) Text(stringResource(R.string.multiplayer_players, now.players.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AreaButton(stringResource(R.string.multiplayer_copy)) { copy(context, now.room) }
                leave()
            }
        }
        is Terracotta.State.Joined -> PojarushCard {
            CardTitle(stringResource(R.string.multiplayer_joined))
            Text(now.address, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AccentText)
            Hint(stringResource(R.string.multiplayer_joined_desc))
            if (now.players.isNotEmpty()) Text(stringResource(R.string.multiplayer_players, now.players.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AreaButton(stringResource(R.string.multiplayer_copy)) { copy(context, now.address) }
                leave()
            }
        }
    }
    Hint(Terracotta.CREDIT)
}
