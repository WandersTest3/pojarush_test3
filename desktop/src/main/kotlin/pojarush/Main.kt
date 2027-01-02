package com.wanderstest3.pojarush.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.Donors
import com.wanderstest3.pojarush.Locales
import com.wanderstest3.pojarush.PojarushScreen
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.Shell
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.multiplayer.Friends
import com.wanderstest3.pojarush.ui.Areas
import com.wanderstest3.pojarush.ui.Openings
import com.wanderstest3.pojarush.ui.PojarushAlert
import com.wanderstest3.pojarush.ui.PojarushTheme
import com.wanderstest3.pojarush.ui.UiPrefs
import com.wanderstest3.pojarush.ui.WallpaperBackground
import com.wanderstest3.pojarush.ui.pojarushBackgroundBrush
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Frame
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** The window the phone's pages were drawn for, which grow with this one. */
private const val WIDE = 960f
private const val TALL = 500f

fun main() {
    Thread.setDefaultUncaughtExceptionHandler { _, why -> Journal.write("ERROR", "Pojarush", "Uncaught", why) }
    if (!OneLauncher.first()) return
    val context = System.context
    Texts.use(Locales.saved(context))
    HorizonManager.attach(context)
    Accounts.init(context)
    UiPrefs.load(context)
    Areas.load(context)
    Openings.load(System.window)
    Openings.arrive()
    thread(isDaemon = true) {
        runCatching { if (ControlSettings(context).cleanLogs) HorizonManager.pruneLogs() }
        runCatching { Donors.refresh(context) }
        EventQueue.invokeLater { Openings.load(System.window) }
    }
    application {
        val state = rememberWindowState(size = DpSize(1180.dp, 690.dp), position = WindowPosition(Alignment.Center))
        var leaving by remember { mutableStateOf(false) }
        Window(
            onCloseRequest = { if (Games.any || Friends.state.value.on) leaving = true else System.leave() },
            state = state, title = "Pojarush", icon = painterResource(R.drawable.ic_launcher_art),
            onKeyEvent = { it.type == KeyEventType.KeyDown && it.key == Key.Escape && Back.press() },
        ) {
            LaunchedEffect(Unit) {
                System.frame = window
                window.minimumSize = Dimension(860, 500)
            }
            LaunchedEffect(Games.ended) { if (Games.ended > 0) Openings.back() }
            Fitted {
                PojarushTheme {
                    Box(Modifier.fillMaxSize().background(pojarushBackgroundBrush())) {
                        WallpaperBackground()
                        PojarushScreen()
                        if (leaving) LeaveDialog { leaving = false }
                        ToastHost()
                    }
                }
            }
        }
    }
}

/** Everything is as much bigger as the window is than the phone it was drawn for. */
@Composable
private fun Fitted(content: @Composable () -> Unit) {
    val size = LocalWindowInfo.current.containerSize
    val usual = LocalDensity.current
    val grow = minOf(size.width / usual.density / WIDE, size.height / usual.density / TALL).coerceIn(0.9f, 2.4f)
    val density = remember(usual, grow) { Density(usual.density * grow, usual.fontScale) }
    CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides Configuration((size.width / density.density).toInt(), (size.height / density.density).toInt()), content = content)
}

/** With a game open, or friends in the lobby, closing the launcher ends them. */
@Composable
private fun LeaveDialog(onStay: () -> Unit) = PojarushAlert(
    onDismissRequest = onStay,
    title = { Text(stringResource(R.string.exit_title)) },
    confirmButton = { TextButton(onClick = { Shell.exit(System.window) }) { Text(stringResource(R.string.exit_yes)) } },
    dismissButton = { TextButton(onClick = onStay) { Text(stringResource(R.string.exit_no)) } },
)

@Composable
private fun ToastHost() = Box(Modifier.fillMaxSize().padding(bottom = 26.dp), contentAlignment = Alignment.BottomCenter) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (words in Toasts.shown) androidx.compose.runtime.key(words) {
            Text(words.text, Modifier.background(Color(0xEE1B1B22), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Color.White)
            LaunchedEffect(Unit) {
                delay((words.until - java.lang.System.currentTimeMillis()).coerceAtLeast(0))
                Toasts.shown -= words
            }
        }
    }
}

/** A second launcher would write over what the first one does: it only brings the first one to the front. */
private object OneLauncher {
    private val told = File(Places.files, "open")

    fun first(): Boolean {
        val here = InetAddress.getLoopbackAddress()
        val other = runCatching { told.readText().trim().toInt() }.getOrNull()
        if (other != null && runCatching { Socket(here, other).use { it.soTimeout = 2_000; it.getInputStream().read() == MARK } }.getOrDefault(false)) return false
        val door = ServerSocket(0, 4, here)
        told.parentFile.mkdirs()
        told.writeText(door.localPort.toString())
        thread(name = "one-launcher", isDaemon = true) {
            while (true) runCatching {
                door.accept().use { it.getOutputStream().write(MARK) }
                EventQueue.invokeLater {
                    System.frame?.let {
                        it.extendedState = it.extendedState and Frame.ICONIFIED.inv()
                        it.toFront()
                    }
                }
            }
        }
        return true
    }

    private const val MARK = 'P'.code
}
