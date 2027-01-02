package com.wanderstest3.pojarush.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.wanderstest3.pojarush.MicrosoftAuth
import com.wanderstest3.pojarush.MicrosoftLoginActivity
import com.wanderstest3.pojarush.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens Microsoft's own page to sign in, in a window of the launcher's. [onFail] gets why it didn't work, or null when it was closed. */
@Composable
internal fun rememberMicrosoftLogin(onBusy: (Boolean) -> Unit, onFail: (String?) -> Unit, onDone: (Profile) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val code = result.data?.getStringExtra(MicrosoftLoginActivity.EXTRA_CODE)
        if (result.resultCode != Activity.RESULT_OK || code == null) return@rememberLauncherForActivityResult onFail(result.data?.getStringExtra(MicrosoftLoginActivity.EXTRA_ERROR))
        onBusy(true)
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { MicrosoftAuth.loginWithCode(code) } }.onSuccess(onDone).onFailure { onFail(it.message) }
            onBusy(false)
        }
    }
    return { login.launch(Intent(context, MicrosoftLoginActivity::class.java)) }
}
