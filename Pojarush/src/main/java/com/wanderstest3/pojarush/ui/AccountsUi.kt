package com.wanderstest3.pojarush.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.foundation.basicMarquee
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AccountsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles by Accounts.profiles.collectAsStateWithLifecycle()
    val active by Accounts.profile.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var elyUser by rememberSaveable { mutableStateOf("") }
    var elyPass by remember { mutableStateOf("") }
    var elyOpen by remember { mutableStateOf(false) }
    var offlineOpen by rememberSaveable { mutableStateOf(false) }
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
                .onSuccess { Accounts.save(it) }
                .onFailure { e -> error = e.message }
            busy = false
        }
    }

    PojarushCard {
        CardTitle(stringResource(R.string.accounts_title))
        if (profiles.isEmpty()) Hint(stringResource(R.string.account_none))
        profiles.forEach { p ->
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { Accounts.select(p.key) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = active?.key == p.key, onClick = { Accounts.select(p.key) })
                Text(p.name, modifier = Modifier.weight(1f).basicMarquee(), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(
                        when {
                            p.microsoft -> R.string.account_type_microsoft
                            p.ely -> R.string.account_type_ely
                            else -> R.string.account_type_offline
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                TextButton(onClick = { Accounts.remove(p.key) }) { Text(stringResource(R.string.account_remove)) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = { offlineOpen = !offlineOpen; elyOpen = false }) { Text(stringResource(R.string.account_add_offline)) }
            OutlinedButton(enabled = !busy, onClick = {
                error = null
                login.launch(Intent(context, MicrosoftLoginActivity::class.java))
            }) { Text(stringResource(if (busy) R.string.account_signing_in else R.string.account_add_microsoft)) }
            OutlinedButton(onClick = { elyOpen = !elyOpen; offlineOpen = false }) { Text(stringResource(R.string.account_add_ely)) }
        }
        if (offlineOpen) {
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
                    offlineOpen = false
                }) { Text(stringResource(R.string.account_add)) }
            }
            if (name.isNotEmpty() && !Accounts.isValidOfflineName(name)) {
                Text(stringResource(R.string.account_name_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (elyOpen) {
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
                            elyOpen = false
                        }
                        .onFailure { e -> error = e.message }
                    busy = false
                }
            }) { Text(stringResource(R.string.account_ely_login)) }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
    active?.let { SkinCard(it) }
}

@Composable
fun SkinCard(profile: Profile) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<SkinData?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(profile.key, profile.accessToken, version) {
        loading = true
        data = loadSkin(profile)
        loading = false
    }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { Skins.importLocal(context, profile, uri) }
            .onSuccess { version++ }
            .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
    }
    var action by rememberSaveable { mutableStateOf(SkinAction.Idle) }
    PojarushCard {
        CardTitle(stringResource(R.string.skin_title, profile.name))
        if (!profile.microsoft) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("image/png")) }) { Text(stringResource(R.string.skin_choose)) }
                if (Skins.localFile(profile).isFile) {
                    OutlinedButton(onClick = {
                        Skins.clearLocal(profile)
                        version++
                    }) { Text(stringResource(R.string.skin_remove)) }
                }
            }
        }
        val settings = remember { com.wanderstest3.pojarush.controls.ControlSettings(context) }
        var model by remember { mutableStateOf(settings.skinModel) }
        if (!profile.microsoft) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.skin_arms), style = MaterialTheme.typography.bodyMedium)
                FilterChip(selected = model == "wide", onClick = { model = "wide"; settings.skinModel = "wide" }, label = { Text(stringResource(R.string.skin_arms_steve)) })
                FilterChip(selected = model == "slim", onClick = { model = "slim"; settings.skinModel = "slim" }, label = { Text(stringResource(R.string.skin_arms_alex)) })
            }
        }
        val current = data?.let { if (profile.microsoft) it else it.copy(slim = model == "slim") }
        if (current?.skin != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SkinViewer(
                    current,
                    Modifier.size(230.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF2B1A3A)),
                    action = action,
                )
                Column(Modifier.height(230.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SkinAction.entries.forEach { a ->
                        FilterChip(selected = action == a, onClick = { action = a }, label = { Text(stringResource(a.label)) })
                    }
                }
            }
        } else {
            Hint(stringResource(if (loading) R.string.skin_loading else R.string.skin_none))
        }
        Hint(stringResource(if (profile.microsoft) R.string.skin_microsoft_note else R.string.skin_offline_note))
    }
}

/** The account's skin, tried again a few times while the network or a fresh login is not ready. */
private suspend fun loadSkin(profile: Profile): SkinData? {
    repeat(4) { attempt ->
        val data = runCatching { Skins.load(profile) }.getOrNull()
        if (data?.skin != null || !(profile.microsoft || profile.ely)) return data
        kotlinx.coroutines.delay(1500L * (attempt + 1))
    }
    return runCatching { Skins.load(profile) }.getOrNull()
}

@Composable
fun PlayerBadge(profile: Profile, modifier: Modifier = Modifier) {
    var data by remember { mutableStateOf<SkinData?>(null) }
    LaunchedEffect(profile.key, profile.accessToken) {
        data = null
        data = loadSkin(profile)
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(profile.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        val current = data
        if (current?.skin != null) SkinViewer(current, Modifier.size(48.dp), headOnly = true)
        else Box(Modifier.size(48.dp))
    }
}
