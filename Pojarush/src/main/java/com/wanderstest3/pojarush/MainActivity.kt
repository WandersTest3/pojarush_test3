package com.wanderstest3.pojarush

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.ui.Areas
import com.wanderstest3.pojarush.ui.PojarushTheme
import com.wanderstest3.pojarush.ui.Tutorial

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.wanderstest3.pojarush.Locales.wrap(newBase))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Fullscreen.apply(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fullscreen.apply(this)
        com.wanderstest3.pojarush.ui.UiPrefs.load(this)
        com.wanderstest3.pojarush.ui.Areas.load(this)
        GithubAccount.load(this)
        GoogleAccount.load(this)
        com.wanderstest3.pojarush.ui.Tutorial.load(this, setUpBefore = ControlSettings(this).wallpaperOnboardingDone)
        com.wanderstest3.pojarush.ui.Openings.load(this)
        if (savedInstanceState == null) com.wanderstest3.pojarush.ui.Openings.arrive()
        setContent {
            PojarushTheme {
                Box(modifier = Modifier.fillMaxSize().background(com.wanderstest3.pojarush.ui.pojarushBackgroundBrush())) {
                    com.wanderstest3.pojarush.ui.WallpaperBackground()
                    PojarushScreen()
                }
            }
        }
        askNotifications()
        playIfAsked(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        playIfAsked(intent)
    }

    private fun playIfAsked(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra("com.wanderstest3.pojarush.PLAY", false) != true) return
        intent.removeExtra("com.wanderstest3.pojarush.PLAY")
        if (!HorizonManager.isSupported() || !HorizonManager.isPrepared()) return
        Thread {
            runCatching { HorizonManager.play(this, Accounts.profile.value) }
                .onFailure { runOnUiThread { Toast.makeText(this, it.message ?: it.toString(), Toast.LENGTH_LONG).show() } }
        }.start()
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("pojarush_launcher", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit().putBoolean("asked_notifications", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
    }

    private val music by lazy { com.wanderstest3.pojarush.music.MusicOnScreen(this) }

    override fun onPause() {
        music.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        music.onResume()
        com.wanderstest3.pojarush.ui.Openings.back()
        Thread {
            runCatching { Donors.refresh(applicationContext) }
            runOnUiThread { com.wanderstest3.pojarush.ui.Openings.load(this) }
        }.start()
    }
}
