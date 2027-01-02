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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.PojarushApp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.falcon.Falcon
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.javaedition.JavaLaunch
import com.wanderstest3.pojarush.multiplayer.Friends
import com.wanderstest3.pojarush.multiplayer.Terracotta
import java.io.File

internal fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Terracotta", text))
    Toast.makeText(context, R.string.multiplayer_copied, Toast.LENGTH_SHORT).show()
}

/** To play with friends: a lobby of this player's, or the code of somebody's. The page of the floating menu, and a window on the home page. */
@Composable
fun MultiplayerPage() {
    val context = LocalContext.current
    val profile by Accounts.profile.collectAsStateWithLifecycle()
    // In a game, where it writes what it does.
    val (log, game) = remember {
        when (PojarushApp.process) {
            "java" -> JavaLaunch.last()?.let { File(it.gameDir, "logs/pojarush.log") to "Java ${it.game}" }
            "horizon" -> HorizonManager.gameLog to "Rust ${HorizonManager.version.game}"
            "falcon" -> Falcon.log to "C++ ${Falcon.GAME}"
            else -> null
        } ?: (null to "")
    }
    val state by Friends.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { Friends.look() }
    var code by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    val player = profile
    val leave = @Composable { AreaButton(stringResource(R.string.multiplayer_leave)) { Friends.leave(context) } }
    val members = @Composable { if (state.members.size > 1) Text(stringResource(R.string.multiplayer_players, state.members.joinToString(", ") { it.name }), style = MaterialTheme.typography.bodySmall) }
    when (state.kind) {
        Friends.Kind.OFF, Friends.Kind.FAILED -> {
            if (state.kind == Friends.Kind.FAILED) PojarushCard { Text(stringResource(R.string.multiplayer_failed, state.reason), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            // Falcon has no way to open its worlds to others.
            if (player != null && PojarushApp.process != "falcon") PojarushCard {
                CardTitle(stringResource(R.string.multiplayer_host))
                Hint(stringResource(R.string.multiplayer_host_desc))
                AreaButton(stringResource(R.string.multiplayer_host_button)) { Friends.host(context, player, log, game) }
            }
            if (player != null) PojarushCard {
                CardTitle(stringResource(R.string.multiplayer_join))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(code, { code = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("U/XXXX-XXXX-XXXX-XXXX") })
                    AreaButton(stringResource(R.string.multiplayer_join_button)) {
                        val room = Terracotta.roomIn(code)
                        if (room == null) Toast.makeText(context, R.string.multiplayer_bad_code, Toast.LENGTH_LONG).show() else Friends.join(context, room, player, log, game)
                    }
                }
                Hint(stringResource(R.string.multiplayer_join_desc))
            }
        }
        Friends.Kind.DOWNLOADING -> PojarushCard {
            Text(stringResource(R.string.multiplayer_downloading, (state.part * 100).toInt()))
            leave()
        }
        Friends.Kind.OPENING, Friends.Kind.JOINING -> PojarushCard {
            Text(stringResource(R.string.multiplayer_connecting))
            leave()
        }
        Friends.Kind.HOSTING -> PojarushCard {
            CardTitle(stringResource(R.string.multiplayer_room))
            Text(state.room, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AccentText)
            Hint(stringResource(R.string.multiplayer_room_desc))
            members()
            if (state.world.open) Text(stringResource(R.string.lobby_world_open), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF58D68D))
            else if (log == null) Hint(stringResource(R.string.lobby_open_hint))
            else {
                Text(stringResource(R.string.multiplayer_open_lan), style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(R.string.multiplayer_port)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    AreaButton(stringResource(R.string.ok)) { port.toIntOrNull()?.takeIf { it in 1..65535 }?.let { Friends.world(context, it) } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AreaButton(stringResource(R.string.multiplayer_copy)) { copy(context, state.room) }
                leave()
            }
        }
        Friends.Kind.JOINED -> PojarushCard {
            CardTitle(stringResource(R.string.multiplayer_joined))
            members()
            if (state.world.open) {
                Text(state.address, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AccentText)
                if (state.world.game.isNotEmpty()) Text("${stringResource(R.string.lobby_world_open)} · ${state.world.game}", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF58D68D))
                Hint(stringResource(R.string.multiplayer_joined_desc))
            } else Hint(stringResource(R.string.lobby_wait_world, state.members.firstOrNull { it.host }?.name.orEmpty()))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.world.open) AreaButton(stringResource(R.string.multiplayer_copy)) { copy(context, state.address) }
                leave()
            }
        }
    }
    Hint(Terracotta.CREDIT)
}
