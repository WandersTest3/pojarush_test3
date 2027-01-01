package com.wanderstest3.pojarush.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.GoogleAccount
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private suspend fun openGoogle(context: Context) {
    runCatching {
        val page = withContext(Dispatchers.IO) { GoogleAccount.page(context) }
        context.startActivity(Intent(Intent.ACTION_VIEW, page))
    }.onFailure { Toast.makeText(context, it.message ?: it.toString(), Toast.LENGTH_LONG).show() }
}

/** Asks for the Google account as soon as Minecraft in Rust begins to download. */
@Composable
fun GoogleHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by HorizonManager.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val busy = state is HorizonManager.State.Running
    LaunchedEffect(busy) {
        if (!busy || GoogleAccount.signedIn) return@LaunchedEffect
        withContext(Dispatchers.IO) { GoogleAccount.look(context) }
        open = GoogleAccount.asks(context)
    }
    if (!open || GoogleAccount.signedIn) return
    PojarushAlert(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.google_title)) },
        text = { Text(stringResource(R.string.google_desc)) },
        confirmButton = {
            TextButton(onClick = {
                open = false
                scope.launch { openGoogle(context) }
            }) { Text(stringResource(R.string.google_sign_in)) }
        },
        dismissButton = {
            TextButton(onClick = {
                open = false
                GoogleAccount.later(context)
            }) { Text(stringResource(R.string.version_ready_later)) }
        },
    )
}

/** Under the launcher's ID: whose it is, or the way to sign in. */
@Composable
fun GoogleRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { GoogleAccount.look(context) } }
    if (GoogleAccount.signedIn) Hint(stringResource(R.string.google_kept))
    else if (GoogleAccount.available) TextButton(onClick = { scope.launch { openGoogle(context) } }) { Text(stringResource(R.string.google_sign_in)) }
}
