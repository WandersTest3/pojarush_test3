package com.wanderstest3.pojarush

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wanderstest3.pojarush.controls.HudSite
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/** The player's GitHub account, with which their HUDs go to the mods site.
 *
 * They sign in at the site itself, in their own browser: the launcher never sees a password. What
 * the site gives back is closed with a key made for that one sign-in, which never leaves the phone. */
object GithubAccount {
    private const val PREFS = "pojarush_github"
    private const val PAGE = "launcher-login.html"
    /** How long the player has to come back from the browser. */
    private const val PATIENCE = 30 * 60_000L
    private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)

    var login by mutableStateOf<String?>(null)
        private set
    @Volatile var token: String? = null
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        val kept = prefs(context)
        token = kept.getString("token", null)
        login = kept.getString("login", null).takeIf { token != null }
    }

    private const val URL_SAFE = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

    /** The page to sign in at. Makes a key, which takes a moment: not on the main thread. */
    fun page(context: Context): Uri {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val state = Base64.encodeToString(ByteArray(24).also(SecureRandom()::nextBytes), URL_SAFE)
        prefs(context).edit().putString("state", state).putString("key", Base64.encodeToString(pair.private.encoded, Base64.NO_WRAP))
            .putLong("asked", System.currentTimeMillis()).apply()
        return Uri.parse(HudSite.SITE + PAGE).buildUpon().encodedFragment("k=" + Base64.encodeToString(pair.public.encoded, URL_SAFE) + "&s=$state").build()
    }

    /** What the browser came back with; false when it isn't the answer to this launcher's question. */
    fun receive(context: Context, answer: Uri): Boolean {
        val kept = prefs(context)
        val state = kept.getString("state", null) ?: return false
        val key = kept.getString("key", null) ?: return false
        if (answer.getQueryParameter("s") != state || System.currentTimeMillis() - kept.getLong("asked", 0) !in 0..PATIENCE) return false
        val said = runCatching {
            val secret = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(key, Base64.NO_WRAP)))
            val cipher = Cipher.getInstance("RSA/ECB/OAEPPadding").apply { init(Cipher.DECRYPT_MODE, secret, OAEP) }
            JSONObject(String(cipher.doFinal(Base64.decode(answer.getQueryParameter("d"), URL_SAFE)), Charsets.UTF_8))
        }.getOrNull() ?: return false
        val name = said.optString("u").takeIf { it.matches(Regex("[A-Za-z0-9-]{1,39}")) } ?: return false
        val pass = said.optString("t").takeIf { it.matches(Regex("[A-Za-z0-9_]{20,255}")) } ?: return false
        kept.edit().clear().putString("token", pass).putString("login", name).apply()
        load(context)
        return true
    }

    fun signOut(context: Context) {
        prefs(context).edit().clear().apply()
        load(context)
    }
}

/** Where the browser hands the sign-in back (`pojarush://github-login`). */
class GithubLoginActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Locales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val done = intent?.data?.let { GithubAccount.receive(this, it) } == true
        val text = if (done) getString(R.string.hud_login_done, GithubAccount.login) else getString(R.string.hud_login_failed)
        Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
