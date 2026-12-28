package com.wanderstest3.pojarush.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.Donor
import com.wanderstest3.pojarush.Donors
import com.wanderstest3.pojarush.Grant
import com.wanderstest3.pojarush.LauncherId
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinData
import com.wanderstest3.pojarush.Skins
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

fun usd(amount: Double): String = NumberFormat.getNumberInstance().apply {
    minimumFractionDigits = 2
    maximumFractionDigits = 2
}.format(amount)

@Composable
fun LauncherIdRow() {
    val context = LocalContext.current
    val id = remember { LauncherId.get(context) }
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .clickable { LauncherId.copy(context) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(id, modifier = Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        TextButton(onClick = { LauncherId.copy(context) }) { Text(stringResource(R.string.launcher_id_copy)) }
    }
}

@Composable
fun LauncherIdCard() {
    PojarushCard {
        CardTitle(stringResource(R.string.launcher_id_title))
        LauncherIdRow()
        Hint(stringResource(R.string.launcher_id_hint))
    }
}

private enum class DonorStep { Thanks, Form, Done }

@Composable
fun DonorHost() {
    val context = LocalContext.current
    var grant by remember { mutableStateOf<Grant?>(null) }
    var step by remember { mutableStateOf<DonorStep?>(null) }
    var published by remember { mutableStateOf<Donor?>(null) }
    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) { runCatching { Donors.pendingGrant(context) }.getOrNull() }
        if (found != null) {
            grant = found
            step = DonorStep.Thanks
        }
    }
    val current = grant ?: return
    when (step) {
        DonorStep.Thanks -> com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = {},
            modifier = WideDialog,
            properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.donor_thanks_title)) },
            text = {
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.donor_thanks_body))
                    money(context, current.amountUsd, current.amountBrl).takeIf { it.isNotEmpty() }?.let { Text(stringResource(R.string.donor_amount, it), fontWeight = FontWeight.Bold, color = Color(0xFF58D68D)) }
                }
            },
            confirmButton = { Button(onClick = { step = DonorStep.Form }) { Text(stringResource(R.string.donor_continue)) } },
            dismissButton = { TextButton(onClick = { step = null }) { Text(stringResource(R.string.donor_later)) } },
        )
        DonorStep.Form -> DonorForm(current, onDismiss = { step = null }) {
            published = it
            step = DonorStep.Done
        }
        DonorStep.Done -> com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { step = null },
            modifier = WideDialog,
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.donor_thanks_title)) },
            text = {
                val until = published?.end?.let { DateFormat.getDateInstance(DateFormat.LONG).format(Date(it)) }.orEmpty()
                Text(stringResource(R.string.donor_published, until))
            },
            confirmButton = { Button(onClick = { step = null }) { Text(stringResource(R.string.donation_close)) } },
        )
        null -> {}
    }
}

private fun pngBytes(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

private fun validSkin(bitmap: Bitmap): Boolean =
    bitmap.width in setOf(64, 128, 256) && (bitmap.height == bitmap.width || bitmap.height * 2 == bitmap.width)

@Composable
private fun DonorForm(grant: Grant, onDismiss: () -> Unit, onPublished: (Donor) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile = Accounts.profile.value
    var name by remember { mutableStateOf(profile?.name.orEmpty().take(16)) }
    var message by remember { mutableStateOf("") }
    var skin by remember { mutableStateOf<Bitmap?>(null) }
    var slim by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val invalid = stringResource(R.string.donor_skin_invalid)
    LaunchedEffect(profile?.key) {
        val p = profile ?: return@LaunchedEffect
        val data = runCatching { Skins.load(p) }.getOrNull() ?: return@LaunchedEffect
        val bitmap = data.skin?.takeIf(::validSkin) ?: return@LaunchedEffect
        skin = bitmap
        slim = if (p.microsoft || p.ely) data.slim else ControlSettings(context).skinModel == "slim"
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val bitmap = runCatching {
            val bytes = Skins.skinOf(context, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false })
        }.getOrNull()
        if (bitmap != null && validSkin(bitmap)) {
            skin = bitmap
            slim = bitmap.width == bitmap.height && (bitmap.getPixel(54 * bitmap.width / 64, 20 * bitmap.width / 64) ushr 24) == 0
        } else {
            Toast.makeText(context, invalid, Toast.LENGTH_LONG).show()
        }
    }
    val nameOk = name.trim().isNotEmpty()
    val messageOk = message.trim().isNotEmpty()
    com.wanderstest3.pojarush.ui.PojarushAlert(
        onDismissRequest = { if (!busy) onDismiss() },
        modifier = WideDialog,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.donor_form_title)) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(150.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF2B1A3A)), contentAlignment = Alignment.Center) {
                        val bitmap = skin
                        if (bitmap != null) SkinViewer(SkinData(bitmap, null, slim), Modifier.size(150.dp))
                        else Hint(stringResource(R.string.donor_no_skin))
                    }
                    OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.skin_choose)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = !slim, onClick = { slim = false }, label = { Text(stringResource(R.string.skin_arms_steve)) })
                        FilterChip(selected = slim, onClick = { slim = true }, label = { Text(stringResource(R.string.skin_arms_alex)) })
                    }
                }
                Column(Modifier.weight(1f).heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.replace("\n", "").take(16) },
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.donor_name)) },
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it.replace("\n", " ").take(32) },
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.donor_message)) },
                        supportingText = { Text("${message.length}/32") },
                    )
                    money(context, grant.amountUsd, grant.amountBrl).takeIf { it.isNotEmpty() }?.let { Text(stringResource(R.string.donor_amount, it), fontWeight = FontWeight.Bold, color = Color(0xFF58D68D)) }
                    Hint(stringResource(R.string.donor_form_hint))
                    error?.let { Text(stringResource(R.string.donor_failed, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && nameOk && messageOk && skin != null,
                onClick = {
                    val bitmap = skin ?: return@Button
                    busy = true
                    error = null
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) { Donors.publish(context, name.trim(), message.trim(), slim, pngBytes(bitmap)) }
                        }.onSuccess(onPublished).onFailure { e -> error = e.message ?: e.toString() }
                        busy = false
                    }
                }
            ) { Text(stringResource(if (busy) R.string.donor_publishing else R.string.donor_publish)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.donor_later)) } },
    )
}
