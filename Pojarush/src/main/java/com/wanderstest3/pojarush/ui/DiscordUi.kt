package com.wanderstest3.pojarush.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.discord.Discord

private val Talking = Color(0xFF58D68D)

/** The account's link, in the launcher. */
@Composable
fun DiscordCard(activity: Activity) {
    if (!Discord.available) return
    remember { Discord.look(activity) }
    var shown by remember { mutableStateOf(Discord.presence) }
    PojarushCard {
        CardTitle("Discord")
        val name = Discord.name
        if (name == null) {
            Hint(stringResource(R.string.discord_link_desc))
            AreaButton(stringResource(if (Discord.link == Discord.Link.OFF) R.string.discord_link else R.string.discord_waiting), enabled = Discord.link != Discord.Link.CONNECTING) { Discord.link(activity) }
        } else {
            Text(stringResource(R.string.discord_linked, name), fontWeight = FontWeight.Bold, color = AccentText)
            SettingSwitch(stringResource(R.string.discord_presence), shown) {
                shown = it
                Discord.presence = it
            }
            Hint(stringResource(R.string.discord_call_where))
            AreaButton(stringResource(R.string.discord_unlink)) { Discord.unlink() }
        }
        Problem()
    }
}

@Composable
private fun Problem() {
    if (Discord.error.isNotEmpty()) Text(Discord.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3)
}

/** The call, in a game's menu. */
@Composable
fun DiscordCall(activity: Activity) {
    remember { Discord.look(activity) }
    if (Discord.name == null) return PojarushCard { Hint(stringResource(R.string.discord_link_first, stringResource(R.string.nav_others))) }
    var code by remember { mutableStateOf("") }
    PojarushCard {
        if (Discord.call == Discord.Call.NONE) {
            Hint(stringResource(R.string.discord_call_desc))
            FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                AreaButton(stringResource(R.string.discord_call_new)) { Discord.join(activity, Discord.newRoom()) }
                OutlinedTextField(code, { code = Discord.codeOf(it) }, Modifier.width(150.dp), singleLine = true, label = { OneLine(stringResource(R.string.discord_code)) })
                AreaButton(stringResource(R.string.discord_call_join), enabled = Discord.complete(code)) { Discord.join(activity, code) }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Discord.room, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AccentText)
                IconAction(R.drawable.ic_px_copy, stringResource(R.string.discord_code), size = 32.dp) {
                    activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Pojarush", Discord.room))
                    Toast.makeText(activity, R.string.launcher_id_copied, Toast.LENGTH_SHORT).show()
                }
                if (Discord.call == Discord.Call.CALLING) Hint(stringResource(R.string.discord_calling))
            }
            Hint(stringResource(R.string.discord_code_give))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (person in Discord.people) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (person.id in Discord.speaking) Talking else MaterialTheme.colorScheme.surfaceVariant))
                    OneLine(if (person.muted) stringResource(R.string.discord_muted, person.name) else person.name)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(Discord.muted, { Discord.mute(!Discord.muted) }, { OneLine(stringResource(R.string.discord_mute)) })
                FilterChip(Discord.deaf, { Discord.deafen(!Discord.deaf) }, { OneLine(stringResource(R.string.discord_deafen)) })
            }
            AreaButton(stringResource(R.string.discord_hang_up), color = MaterialTheme.colorScheme.error) { Discord.hangUp() }
        }
        Problem()
    }
}
