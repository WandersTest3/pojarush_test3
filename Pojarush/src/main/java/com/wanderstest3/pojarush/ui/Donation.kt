package com.wanderstest3.pojarush.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import kotlinx.coroutines.delay

object Donation {
    /** Closed for a while: nobody is asked, and the button only says so. */
    const val OPEN = false

    const val PIX_KEY = "uandersonmoney@gmail.com"
    const val PAYPAL_EMAIL = "leozingameplay2139@gmail.com"

    private const val PREFS = "pojarush_donation"
    private const val ELAPSED = "elapsed_ms"
    private const val STAGE = "stage"
    private const val BUTTON = "button_visible"

    const val STAGE_FIRST = 0
    const val STAGE_SECOND = 1
    const val STAGE_DONE = 2

    private const val FIRST_MS = 2 * 60 * 1000L
    private const val SECOND_MS = 5 * 60 * 1000L

    fun targetMs(stage: Int): Long = if (stage == STAGE_FIRST) FIRST_MS else SECOND_MS

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun elapsed(context: Context): Long = prefs(context).getLong(ELAPSED, 0L)
    fun setElapsed(context: Context, value: Long) = prefs(context).edit().putLong(ELAPSED, value).apply()
    fun stage(context: Context): Int = prefs(context).getInt(STAGE, STAGE_FIRST)
    fun setStage(context: Context, value: Int) = prefs(context).edit().putInt(STAGE, value).apply()
    fun buttonVisible(context: Context): Boolean = prefs(context).getBoolean(BUTTON, false)
    fun showButton(context: Context) = prefs(context).edit().putBoolean(BUTTON, true).apply()

    fun copyEmail(context: Context) = copy(context, "PayPal", PAYPAL_EMAIL)

    fun copyPix(context: Context) = copy(context, "Pix", PIX_KEY)

    private fun copy(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, R.string.donation_copied, Toast.LENGTH_SHORT).show()
    }
}

internal enum class DonationStep { Prompt, Methods, PayPal, Pix }

/** The donation and info windows, which the Play page's buttons open. */
class DonationState(context: Context) {
    internal var stage by mutableStateOf(Donation.stage(context))
    internal var step by mutableStateOf<DonationStep?>(null)
    internal var automatic by mutableStateOf(false)

    /** The donation button shows from the first time the window came up by itself. */
    var buttonVisible by mutableStateOf(Donation.buttonVisible(context))
        internal set
    var info by mutableStateOf(false)

    fun open() {
        automatic = false
        step = DonationStep.Prompt
    }
}

@Composable
fun rememberDonation(): DonationState {
    val context = LocalContext.current
    return remember { DonationState(context) }
}

val WideDialog = Modifier.fillMaxWidth(0.82f).widthIn(max = 760.dp)

@Composable
fun DonationHost(donation: DonationState) {
    val context = LocalContext.current
    var resumed by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }
    val state by HorizonManager.state.collectAsStateWithLifecycle()
    val busy = state is HorizonManager.State.Running
    var stage by donation::stage
    var step by donation::step
    var automatic by donation::automatic

    LaunchedEffect(resumed, busy, step, stage) {
        if (!Donation.OPEN || !resumed || busy || step != null || stage >= Donation.STAGE_DONE) return@LaunchedEffect
        var elapsed = Donation.elapsed(context)
        val target = Donation.targetMs(stage)
        while (elapsed < target) {
            delay(5000)
            elapsed += 5000
            Donation.setElapsed(context, elapsed)
        }
        Donation.showButton(context)
        donation.buttonVisible = true
        automatic = true
        step = DonationStep.Prompt
    }

    fun finishAutomatic() {
        if (stage < Donation.STAGE_DONE) {
            Donation.setStage(context, Donation.STAGE_DONE)
            stage = Donation.STAGE_DONE
        }
    }

    if (donation.info) InfoDialog { donation.info = false }
    if (!busy) BirthdayHost {
        if (!Donation.OPEN) return@BirthdayHost Toast.makeText(context, R.string.donation_closed, Toast.LENGTH_SHORT).show()
        Donation.showButton(context)
        donation.buttonVisible = true
        automatic = false
        step = DonationStep.Methods
    }

    val current = step ?: return
    val askLater = automatic && stage == Donation.STAGE_FIRST

    fun decline() {
        if (automatic) finishAutomatic()
        step = null
    }

    when (current) {
        DonationStep.Prompt -> com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { decline() },
            modifier = WideDialog,
            properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.donation_title)) },
            text = {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.donation_message))
                    Text(stringResource(R.string.donation_question), fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(modifier = Modifier.weight(1f), onClick = {
                            if (automatic) finishAutomatic()
                            step = DonationStep.Methods
                        }) { Text(stringResource(R.string.donation_yes)) }
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { decline() }) { Text(stringResource(R.string.donation_no)) }
                    }
                    if (askLater) {
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            Donation.setElapsed(context, 0L)
                            Donation.setStage(context, Donation.STAGE_SECOND)
                            stage = Donation.STAGE_SECOND
                            step = null
                        }) { Text(stringResource(R.string.donation_later)) }
                    }
                }
            },
            confirmButton = {},
        )
        DonationStep.Methods -> com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { step = null },
            modifier = WideDialog,
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.donation_methods_title)) },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(modifier = Modifier.weight(1f), onClick = { step = DonationStep.Pix }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.donation_pix), fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.donation_pix_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Button(modifier = Modifier.weight(1f), onClick = { step = DonationStep.PayPal }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.donation_paypal), fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.donation_paypal_desc), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Text(stringResource(R.string.donation_id_hint), style = MaterialTheme.typography.bodySmall)
                    LauncherIdRow()
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { step = null }) { Text(stringResource(R.string.donation_close)) } },
        )
        DonationStep.Pix -> com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { step = null },
            modifier = WideDialog,
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.donation_pix)) },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.donation_pix_hint))
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable { Donation.copyPix(context) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(Donation.PIX_KEY, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    }
                    Button(modifier = Modifier.fillMaxWidth(), onClick = { Donation.copyPix(context) }) { Text(stringResource(R.string.donation_copy_pix)) }
                    Text(stringResource(R.string.donation_id_hint), style = MaterialTheme.typography.bodySmall)
                    LauncherIdRow()
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { step = DonationStep.Methods }) { Text(stringResource(R.string.donation_back)) } },
        )
        DonationStep.PayPal -> com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { step = null },
            modifier = WideDialog,
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.donation_paypal)) },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.donation_paypal_hint))
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable { Donation.copyEmail(context) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(Donation.PAYPAL_EMAIL, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    }
                    Button(modifier = Modifier.fillMaxWidth(), onClick = { Donation.copyEmail(context) }) { Text(stringResource(R.string.donation_copy)) }
                    Text(stringResource(R.string.donation_id_hint), style = MaterialTheme.typography.bodySmall)
                    LauncherIdRow()
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { step = DonationStep.Methods }) { Text(stringResource(R.string.donation_back)) } },
        )
    }
}
