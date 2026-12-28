package com.wanderstest3.pojarush.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.ElyAuth
import com.wanderstest3.pojarush.MicrosoftAuth
import com.wanderstest3.pojarush.MicrosoftLoginActivity
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinData
import com.wanderstest3.pojarush.Skins
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bumped when an account's skin changes, so every viewer of it reads it again. */
object SkinState {
    var version by mutableIntStateOf(0)
}

private enum class AccountKind { Microsoft, Ely, Offline }

@Composable
private fun accountType(p: Profile): String = stringResource(
    when {
        p.microsoft -> R.string.account_type_microsoft
        p.ely -> R.string.account_type_ely
        else -> R.string.account_type_offline
    }
)

/** The skin of [profile] as the launcher shows it, read again when it changes. */
@Composable
fun rememberSkin(profile: Profile?): SkinData? {
    val context = LocalContext.current
    val settings = remember { com.wanderstest3.pojarush.controls.ControlSettings(context) }
    var data by remember(profile?.key) { mutableStateOf<SkinData?>(null) }
    val version = SkinState.version
    LaunchedEffect(profile?.key, profile?.accessToken, version) {
        data = profile?.let { SkinCache.read(it, version, settings.skinModel).await() }
    }
    val current = data ?: return null
    return if (profile?.microsoft == true || profile?.ely == true) current else current.copy(slim = settings.skinModel == "slim")
}

/** The accounts: pick one, add one (Microsoft, Ely.by or offline) or remove one, and the active
 * offline account's skin and cape. */
@Composable
fun AccountsDialog(onDismiss: () -> Unit) {
    val profiles by Accounts.profiles.collectAsStateWithLifecycle()
    val active by Accounts.profile.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Profile?>(null) }
    if (adding) {
        PojarushAlert(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.account_add_title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { AddAccountPanel { adding = false } } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    removing?.let { p ->
        PojarushAlert(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.account_remove_confirm, p.name)) },
            confirmButton = {
                TextButton(onClick = {
                    Accounts.remove(p.key)
                    removing = null
                }) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.accounts_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (profiles.isEmpty()) Hint(stringResource(R.string.account_none))
                profiles.forEach { p ->
                    val selected = active?.key == p.key
                    val shape = RoundedCornerShape(12.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth().liquidGlass(shape, selected = selected).clip(shape)
                            .clickable { Accounts.select(p.key) }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StaticHead(p, 30.dp)
                        OneLine(p.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(accountType(p), style = MaterialTheme.typography.labelMedium, color = AccentText)
                        IconAction(R.drawable.ic_px_trash, stringResource(R.string.account_remove)) { removing = p }
                    }
                }
                AreaButton("+  " + stringResource(R.string.account_add_button), Modifier.fillMaxWidth()) { adding = true }
                active?.let { SkinOptions(it) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.donation_close)) } },
    )
}

/** A small square button with one of the launcher's icons. */
@Composable
fun IconAction(icon: Int, description: String, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 30.dp, tint: Color = AccentText, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier.size(size).clip(shape).border(1.dp, tint.copy(alpha = 0.6f), shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(icon), contentDescription = description, tint = tint, modifier = Modifier.size(size * 0.62f))
    }
}

/** Adds an account: Microsoft, Ely.by or offline, side by side; [onAdded] once one is saved. */
@Composable
fun AddAccountPanel(onAdded: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by rememberSaveable { mutableStateOf<AccountKind?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var elyUser by rememberSaveable { mutableStateOf("") }
    var elyPass by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val code = result.data?.getStringExtra(MicrosoftLoginActivity.EXTRA_CODE)
        if (result.resultCode != Activity.RESULT_OK || code == null) {
            error = result.data?.getStringExtra(MicrosoftLoginActivity.EXTRA_ERROR)
            return@rememberLauncherForActivityResult
        }
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { MicrosoftAuth.loginWithCode(code) } }
                .onSuccess {
                    Accounts.save(it)
                    onAdded()
                }
                .onFailure { e -> error = e.message }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Hint(stringResource(R.string.account_add_which))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                AccountKind.Microsoft to stringResource(R.string.account_type_microsoft),
                AccountKind.Ely to stringResource(R.string.account_type_ely),
                AccountKind.Offline to stringResource(R.string.account_type_offline),
            ).forEach { (k, label) ->
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier.weight(1f).liquidGlass(shape, selected = kind == k).clip(shape).clickable(enabled = !busy) {
                        error = null
                        kind = k
                        if (k == AccountKind.Microsoft) login.launch(Intent(context, MicrosoftLoginActivity::class.java))
                    }.padding(vertical = 10.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) { OneLine(if (k == AccountKind.Microsoft && busy) stringResource(R.string.account_signing_in) else label, fontWeight = FontWeight.Bold) }
            }
        }
        when (kind) {
            AccountKind.Offline -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(16) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(R.string.account_name_hint)) },
                        isError = name.isNotEmpty() && !Accounts.isValidOfflineName(name),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
                    )
                    Button(enabled = Accounts.isValidOfflineName(name), onClick = {
                        Accounts.setOfflineName(name)
                        name = ""
                        onAdded()
                    }) { Text(stringResource(R.string.account_add)) }
                }
                if (name.isNotEmpty() && !Accounts.isValidOfflineName(name)) {
                    Text(stringResource(R.string.account_name_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            AccountKind.Ely -> {
                OutlinedTextField(
                    value = elyUser,
                    onValueChange = { elyUser = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.account_ely_user)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = elyPass,
                    onValueChange = { elyPass = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.account_ely_password)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done)
                )
                Hint(stringResource(R.string.account_ely_hint))
                Button(enabled = !busy && elyUser.isNotBlank() && elyPass.isNotEmpty(), onClick = {
                    error = null
                    busy = true
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { ElyAuth.login(elyUser, elyPass) } }
                            .onSuccess {
                                Accounts.save(it)
                                elyPass = ""
                                onAdded()
                            }
                            .onFailure { e -> error = e.message }
                        busy = false
                    }
                }) { Text(stringResource(R.string.account_ely_login)) }
            }
            else -> {}
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** The first run's account step: the accounts there are and a way to add one. */
@Composable
fun AccountsCard() {
    val profiles by Accounts.profiles.collectAsStateWithLifecycle()
    PojarushCard {
        CardTitle(stringResource(R.string.accounts_title))
        profiles.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StaticHead(p, 26.dp)
                OneLine(p.name, Modifier.weight(1f))
                Text(accountType(p), style = MaterialTheme.typography.labelMedium, color = AccentText)
            }
        }
        AddAccountPanel {}
    }
}

/** The skin and cape of an offline (or Ely.by) account: pick a file, remove it, Steve or Alex arms. */
@Composable
fun SkinOptions(profile: Profile) {
    val context = LocalContext.current
    val settings = remember { com.wanderstest3.pojarush.controls.ControlSettings(context) }
    var shown by remember { mutableStateOf(settings.showToPlayers) }
    LaunchedEffect(shown, profile.key, SkinState.version) { com.wanderstest3.pojarush.Players.tell(context) }
    SettingSwitch(stringResource(R.string.players_show), shown) {
        shown = it
        settings.showToPlayers = it
    }
    Hint(stringResource(R.string.players_show_desc))
    if (profile.microsoft) {
        Hint(stringResource(R.string.skin_microsoft_note))
        return
    }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    var hasLocal by remember(profile.key, SkinState.version) { mutableStateOf(Skins.localFile(profile).isFile) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { Skins.importLocal(context, profile, uri) }
            .onSuccess {
                Skins.writeModel(profile, com.wanderstest3.pojarush.controls.ControlSettings(context).skinModel)
                SkinState.version++
                hasLocal = true
            }
            .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
    }
    var hasCape by remember(profile.key, SkinState.version) { mutableStateOf(Skins.capeFile(profile).isFile) }
    val capePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { Skins.importCape(context, profile, uri) }
            .onSuccess { SkinState.version++ }
            .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
    }
    var model by remember { mutableStateOf(settings.skinModel) }
    Text(stringResource(R.string.skin_title, profile.name), style = MaterialTheme.typography.titleSmall, color = AccentText, fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        AreaButton(stringResource(R.string.skin_choose)) { picker.launch(arrayOf("image/*")) }
        if (hasLocal) AreaButton(stringResource(R.string.skin_remove)) {
            Skins.clearLocal(profile)
            hasLocal = false
            SkinState.version++
        }
        AreaButton(stringResource(R.string.cape_choose)) { capePicker.launch(arrayOf("image/*")) }
        if (hasCape) AreaButton(stringResource(R.string.cape_remove)) {
            Skins.clearCape(profile)
            hasCape = false
            SkinState.version++
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.skin_arms), style = MaterialTheme.typography.bodyMedium)
        FilterChip(selected = model == "wide", onClick = { model = "wide"; settings.skinModel = "wide"; Skins.writeModel(profile, "wide"); SkinState.version++ }, label = { OneLine(stringResource(R.string.skin_arms_steve)) })
        FilterChip(selected = model == "slim", onClick = { model = "slim"; settings.skinModel = "slim"; Skins.writeModel(profile, "slim"); SkinState.version++ }, label = { OneLine(stringResource(R.string.skin_arms_alex)) })
    }
}

/** The account's face, front on and still. */
@Composable
fun StaticHead(profile: Profile, size: androidx.compose.ui.unit.Dp) {
    val data = rememberSkin(profile)
    if (data?.skin != null) SkinViewer(data, Modifier.size(size), headOnly = true, spin = false, startAngle = 0f)
    else Box(Modifier.size(size))
}

/** The player's whole skin, turning, on the play page; it crouches while it is held. */
@Composable
fun HomeSkin(profile: Profile?, modifier: Modifier = Modifier) {
    val data = rememberSkin(profile)
    if (data?.skin == null) return Box(modifier)
    val opening = Openings.chosen
    if (Openings.waiting) {
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Openings.waiting = false } }
        CaveOpening(data, modifier) { Openings.waiting = false }
    } else androidx.compose.runtime.key(opening) {
        val stands = opening != Openings.NONE
        SkinViewer(data, modifier, crouches = true, spin = !stands, startAngle = if (stands) CaveScene.LOOKS else 25f)
    }
}

/** What each account's skin was last read as: several places show the same one at once. */
private object SkinCache {
    private class Read(val version: Int, val token: String, val skin: Deferred<SkinData?>)

    private val reads = HashMap<String, Read>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Synchronized
    fun read(profile: Profile, version: Int, arms: String): Deferred<SkinData?> {
        val last = reads[profile.key]
        if (last != null && last.version == version && last.token == profile.accessToken &&
            (!last.skin.isCompleted || last.skin.getCompleted()?.skin != null)
        ) return last.skin
        val skin = scope.async { fetchSkin(profile, arms) }
        reads[profile.key] = Read(version, profile.accessToken, skin)
        return skin
    }

    /** Tried again a few times while the network or a fresh login is not ready. */
    private suspend fun fetchSkin(profile: Profile, arms: String): SkinData? {
        repeat(4) { attempt ->
            val data = runCatching { Skins.load(profile, arms) }.getOrNull()
            if (data?.skin != null || !(profile.microsoft || profile.ely)) return data
            kotlinx.coroutines.delay(1500L * (attempt + 1))
        }
        return null
    }
}

/** The account's name and, in the corner, its head turning, in the same big pixels as the skin
 * on the play page. */
@Composable
fun PlayerBadge(profile: Profile, modifier: Modifier = Modifier) {
    val data = rememberSkin(profile)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
        Text(
            profile.name,
            Modifier.weight(1f, fill = false).clip(shape).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                .border(1.dp, UiPrefs.accent.copy(alpha = 0.80f), shape).padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (data?.skin != null) SkinViewer(data, Modifier.size(38.dp), headOnly = true, pixels = 3)
        else Box(Modifier.size(38.dp))
    }
}
