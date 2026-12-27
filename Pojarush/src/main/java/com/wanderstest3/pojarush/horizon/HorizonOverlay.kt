package com.wanderstest3.pojarush.horizon

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import com.wanderstest3.pojarush.ui.liquidGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.GameHost
import com.wanderstest3.pojarush.controls.Games
import com.wanderstest3.pojarush.ui.Change
import com.wanderstest3.pojarush.ui.ControlEditor
import com.wanderstest3.pojarush.ui.ControlsSettings
import com.wanderstest3.pojarush.ui.LayoutSettings
import com.wanderstest3.pojarush.ui.MouseSettings
import com.wanderstest3.pojarush.ui.PojarushTheme
import com.wanderstest3.pojarush.ui.ResolutionSettings

@SuppressLint("ViewConstructor")
class HorizonOverlay<A>(private val activity: A) : FrameLayout(activity), ControlsHost where A : android.app.Activity, A : GameHost {
    private companion object {
        const val KEYBOARD_TRIES = 8
        const val KEYBOARD_RETRY_MS = 120L
        const val KEYBOARD_SETTLES_MS = 1000L
        const val FIELD_CLICK_MS = 700L
    }

    private enum class Panel { NONE, SETTINGS, EDITOR, SEND_KEY }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val settings = ControlSettings(activity)
    private val defaultName = activity.getString(R.string.controls_default_name)
    private val controls = ControlsView(activity, this, settings, ControlLayouts.load(activity, settings.layout, defaultName))
    private val keyMap: KeyCharacterMap = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
    private var panel by mutableStateOf(Panel.NONE)
    private var confirmClose by mutableStateOf(false)
    private var mouseOn by mutableStateOf(controls.virtualMouse)
    private var hiddenOn by mutableStateOf(settings.controlsHidden)

    private val textInput = GameTextInput(
        context,
        onText = { typeText(it) },
        onDelete = { activity.tapKey(KeyEvent.KEYCODE_DEL) },
        onKey = { event -> activity.dispatchKeyToGame(event) },
        onEnter = {
            activity.tapKey(KeyEvent.KEYCODE_ENTER)
            hideKeyboard()
        }
    )

    private var typingSince = 0L
    private var keyboardTries = 0
    private val keyboardRetry = Runnable { if (!activity.keyboardOpen) showKeyboard(keyboardTries) }

    /** The last click in a menu: when, and at which height of the screen. */
    private var clickedAt = 0L
    private var clickedY = 0f

    /** Opens the keyboard for a click on the text field that has, or just got, the focus. */
    private fun keyboardForClick() {
        if (!controls.typing || SystemClock.uptimeMillis() - clickedAt > FIELD_CLICK_MS) return
        if (clickedY < Games.link.fieldTop() || clickedY > Games.link.fieldBottom()) return
        clickedAt = 0L
        if (!hasRealKeyboard() && !activity.keyboardOpen) showKeyboard()
    }

    /** A keyboard with letters plugged in or paired. Some phones report their own buttons, or a
     * controller, as a keyboard that is out, and nothing could be typed there. */
    private fun hasRealKeyboard(): Boolean {
        if (resources.configuration.hardKeyboardHidden != android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO) return false
        return InputDevice.getDeviceIds().any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            !device.isVirtual && device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || device.isExternal)
        }
    }

    /** The game's text field took the focus: the keyboard opens for a click on it, or by itself with
     * the setting for it, unless a real one types; it closes when the field is left. */
    private fun setTyping(on: Boolean) {
        if (controls.typing == on) return
        controls.typing = on
        if (on) typingSince = SystemClock.uptimeMillis()
        if (!on) {
            if (textInput.hasFocus()) hideKeyboard()
        } else if (settings.autoKeyboard) {
            if (!hasRealKeyboard()) showKeyboard()
        } else {
            keyboardForClick()
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (panel != Panel.EDITOR) controls.setCaptured(Games.link.isCaptured())
            controls.syncPointerCapture()
            controls.menuHold = panel != Panel.NONE
            setTyping(Games.link.isTyping())
            activity.fieldBottom = if (controls.typing) Games.link.fieldBottom() else 1f
            controls.resumeIfPossible()
            uiHandler.postDelayed(this, 100)
        }
    }

    fun physicalUsed(controller: Boolean) = controls.physicalUsed(controller)

    /** Whether a panel of the launcher's is over the game, which then gets no keys. */
    val menuOpen: Boolean get() = panel != Panel.NONE || confirmClose

    /** Android gives the captured mouse to whichever view has the focus, which before Android 12
     * moves by itself when a real keyboard or mouse is used: from every one of them it gets here. */
    fun takesMouseOf(view: android.view.View) {
        view.setOnCapturedPointerListener { _, event -> !menuOpen && controls.onCapturedPointerEvent(event) }
    }

    init {
        controls.onMenuClick = { y ->
            clickedAt = SystemClock.uptimeMillis()
            clickedY = y
            keyboardForClick()
        }
        controls.onHideControls = {
            settings.controlsHidden = !settings.controlsHidden
            hiddenOn = settings.controlsHidden
            controls.invalidate()
        }
        addView(textInput, LayoutParams(1, 1))
        takesMouseOf(textInput)
        takesMouseOf(this)
        addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val panels = ComposeView(context).apply { setContent { PojarushTheme { OverlayUi() } } }
        takesMouseOf(panels)
        addView(panels, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        uiHandler.post(poll)
    }

    override fun onDetachedFromWindow() {
        uiHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    override fun sendKey(code: Int, down: Boolean) = activity.sendKey(code, down)

    fun mouseButton(button: Int, down: Boolean) = controls.mouseButton(button, down)

    fun back(): Boolean = when (panel) {
        Panel.NONE -> false
        Panel.EDITOR -> {
            closeEditor()
            true
        }
        else -> {
            panel = Panel.NONE
            true
        }
    }

    override fun toggleMenu() {
        if (panel == Panel.EDITOR) return
        controls.pause()
        mouseOn = controls.virtualMouse
        hiddenOn = settings.controlsHidden
        panel = if (panel == Panel.NONE) Panel.SETTINGS else Panel.NONE
    }

    private fun apply(change: Change) {
        when (change) {
            Change.LAYOUT -> controls.setLayout(ControlLayouts.load(activity, settings.layout, defaultName))
            Change.CONTROLS, Change.MOUSE -> controls.reloadSettings()
            Change.MENU_BUTTON -> {
                controls.reloadSettings()
                controls.relayout()
            }
            Change.RESOLUTION -> activity.applyResolution()
        }
        mouseOn = controls.virtualMouse
        hiddenOn = settings.controlsHidden
    }

    private fun openEditor() {
        panel = Panel.EDITOR
        controls.setEditMode(true)
    }

    private fun closeEditor() {
        controls.setEditMode(false)
        controls.setLayout(ControlLayouts.load(activity, settings.layout, defaultName))
        panel = Panel.NONE
    }

    @Composable
    private fun OverlayUi() {
        when (panel) {
            Panel.NONE -> {}
            Panel.SETTINGS -> SettingsPanel()
            Panel.SEND_KEY -> SendKeyPanel()
            Panel.EDITOR -> ControlEditor(controls, settings) { closeEditor() }
        }
        if (confirmClose) {
            com.wanderstest3.pojarush.ui.PojarushAlert(
                onDismissRequest = { confirmClose = false },
                title = { androidx.compose.material3.Text(stringResource(R.string.overlay_close_game)) },
                text = { androidx.compose.material3.Text(stringResource(R.string.overlay_close_game_confirm)) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        confirmClose = false
                        activity.finish()
                    }) { androidx.compose.material3.Text(stringResource(R.string.overlay_close_game)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { confirmClose = false }) {
                        androidx.compose.material3.Text(stringResource(android.R.string.cancel))
                    }
                },
            )
        }
    }

    @Composable
    private fun QuickChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
        FilterChip(selected = selected, onClick = onClick, label = { Text(label, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee()) })
    }

    private enum class Tab(val label: Int, val icon: Int) {
        Controls(R.string.nav_controls, R.drawable.ic_px_controls),
        Mouse(R.string.nav_mouse, R.drawable.ic_px_mouse),
        Graphics(R.string.nav_graphics, R.drawable.ic_px_graphics),
        Music(R.string.nav_music, R.drawable.ic_px_music),
        Download(R.string.registry_tab_download, R.drawable.ic_px_packs),
    }

    @Composable
    private fun TabItem(tab: Tab, selected: Boolean, onClick: () -> Unit) {
        Row(
            modifier = Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(14.dp), selected = selected).clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            androidx.compose.material3.Icon(
                androidx.compose.ui.res.painterResource(tab.icon), contentDescription = null,
                tint = if (selected) Color.White else com.wanderstest3.pojarush.ui.AccentText,
                modifier = Modifier.size(22.dp),
            )
            Text(stringResource(tab.label), maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(),
                style = MaterialTheme.typography.labelLarge, color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface)
        }
    }

    @Composable
    private fun PanelButton(icon: Int, label: String, danger: Boolean = false, onClick: () -> Unit) {
        val shape = RoundedCornerShape(12.dp)
        val tint = if (danger) MaterialTheme.colorScheme.error else com.wanderstest3.pojarush.ui.AccentText
        Row(
            modifier = Modifier.width(150.dp).liquidGlass(shape).clip(shape).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Text(label, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(), style = MaterialTheme.typography.labelLarge, color = tint)
        }
    }

    @Composable
    private fun SettingsPanel() {
        var tab by remember { mutableStateOf(Tab.Controls) }
        Box(
            modifier = Modifier.fillMaxSize().background(Color(0x99000000)).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {},
            contentAlignment = Alignment.Center
        ) {
            val shape = RoundedCornerShape(18.dp)
            Row(
                modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.92f).clip(shape)
                    .background(MaterialTheme.colorScheme.background)
                    .border(1.5.dp, MaterialTheme.colorScheme.outline, shape)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.width(118.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Tab.entries.forEach { t -> TabItem(t, tab == t) { tab = t } }
                }
                Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // The catalog needs the height, so there the two buttons are side by side.
                        if (tab == Tab.Download) {
                            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                            PanelButton(R.drawable.ic_px_close_game, stringResource(R.string.overlay_close_game), danger = true) { confirmClose = true }
                            PanelButton(R.drawable.ic_px_close, stringResource(R.string.overlay_close)) { panel = Panel.NONE }
                        } else Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            QuickChip(stringResource(R.string.overlay_send_key)) {
                                panel = Panel.SEND_KEY
                            }
                            QuickChip(stringResource(R.string.overlay_hide_controls), hiddenOn) {
                                settings.controlsHidden = !settings.controlsHidden
                                hiddenOn = settings.controlsHidden
                                controls.invalidate()
                            }
                            QuickChip(stringResource(if (mouseOn) R.string.overlay_mouse_on else R.string.overlay_mouse_off), mouseOn) {
                                controls.setVirtualMouse(!controls.virtualMouse)
                                mouseOn = controls.virtualMouse
                            }
                            QuickChip(stringResource(R.string.overlay_keyboard)) {
                                panel = Panel.NONE
                                toggleKeyboard()
                            }
                        }
                        if (tab != Tab.Download) Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
                            PanelButton(R.drawable.ic_px_close, stringResource(R.string.overlay_close)) { panel = Panel.NONE }
                            PanelButton(R.drawable.ic_px_close_game, stringResource(R.string.overlay_close_game), danger = true) { confirmClose = true }
                        }
                    }
                    if (tab == Tab.Download) com.wanderstest3.pojarush.ui.InGameDownloads()
                    else Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (tab) {
                            Tab.Controls -> {
                                LayoutSettings(settings, onEdit = { openEditor() }, onChange = ::apply)
                                ControlsSettings(settings, ::apply)
                                com.wanderstest3.pojarush.ui.MenuButtonSettings(settings, ::apply)
                            }
                            Tab.Mouse -> MouseSettings(settings, ::apply)
                            Tab.Music -> {
                                com.wanderstest3.pojarush.ui.PojarushCard { MusicSettings() }
                                com.wanderstest3.pojarush.ui.MusicPage { activity.music.refresh() }
                            }
                            Tab.Graphics -> ResolutionSettings(settings, ::apply)
                            Tab.Download -> {}
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun MusicSettings() {
        val music = activity.music
        var enabled by remember { mutableStateOf(settings.gameMusic) }
        var paused by remember { mutableStateOf(music.paused) }
        var shuffle by remember { mutableStateOf(settings.musicShuffle) }
        if (!music.available) {
            Text(stringResource(R.string.game_music_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.game_music_enable), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Switch(checked = enabled, onCheckedChange = {
                enabled = it
                settings.gameMusic = it
                music.refresh()
            })
        }
        if (enabled && music.available) {
            com.wanderstest3.pojarush.ui.SettingSlider(
                stringResource(R.string.game_music_volume), settings.gameMusicVolume, 0f..1f, 0.05f, { "${Math.round(it * 100)}%" }, default = 0.4f
            ) {
                settings.gameMusicVolume = it
                music.refresh()
            }
            music.nowPlaying?.let {
                Text(stringResource(R.string.music_now_playing, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickChip(stringResource(if (paused) R.string.game_music_play else R.string.game_music_pause), paused) {
                    paused = !paused
                    music.setPaused(paused)
                }
                QuickChip(stringResource(R.string.music_next)) { music.next() }
                QuickChip(stringResource(R.string.music_shuffle), shuffle) {
                    shuffle = !shuffle
                    settings.musicShuffle = shuffle
                }
            }
        }
    }

    @Composable
    private fun SendKeyPanel() {
        val names = remember {
            com.wanderstest3.pojarush.controls.ActionCatalog.all(context).associate { (name, action) -> action to name }
        }
        val chosen = remember { androidx.compose.runtime.mutableStateListOf<com.wanderstest3.pojarush.controls.Action.Key>() }
        Box(
            modifier = Modifier.fillMaxSize().background(Color(0x99000000)).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { panel = Panel.SETTINGS },
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.85f).clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.background).padding(12.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.overlay_send_key), style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (chosen.isEmpty()) stringResource(R.string.overlay_send_keys_hint)
                            else chosen.joinToString(" + ") { names[it] ?: "?" },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (chosen.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFB98BDB)
                        )
                    }
                    TextButton(onClick = { chosen.clear() }, enabled = chosen.isNotEmpty()) {
                        Text(stringResource(R.string.overlay_send_keys_clear))
                    }
                    TextButton(onClick = {
                        val keys = chosen.map { it.code }
                        panel = Panel.NONE
                        sendCombo(keys)
                    }, enabled = chosen.isNotEmpty()) { Text(stringResource(R.string.overlay_send_keys_send)) }
                    TextButton(onClick = { panel = Panel.SETTINGS }) { Text(stringResource(R.string.overlay_close)) }
                }
                com.wanderstest3.pojarush.ui.VisualKeyboard(showSpecials = false, selected = chosen) { action ->
                    if (action is com.wanderstest3.pojarush.controls.Action.Key) {
                        if (action in chosen) chosen.remove(action)
                        else if (chosen.size < 4) chosen.add(action)
                    }
                }
            }
        }
    }

    private fun sendCombo(keys: List<Int>) {
        if (keys.isEmpty()) return
        val step = 40L
        var at = 120L
        keys.forEach { code ->
            uiHandler.postDelayed({ activity.sendKey(code, true) }, at)
            at += step
        }
        at += 60L
        keys.asReversed().forEach { code ->
            uiHandler.postDelayed({ activity.sendKey(code, false) }, at)
            at += step
        }
    }

    override fun toggleKeyboard() {
        // The button that opened the chat may ask for the keyboard as well, once it is already up.
        val justOpened = SystemClock.uptimeMillis() - typingSince < KEYBOARD_SETTLES_MS
        if (textInput.hasFocus() && activity.keyboardOpen && !justOpened) hideKeyboard() else showKeyboard()
    }

    /** Opens the phone's keyboard on the view that types into the game. Android refuses while the
     * view's focus is still on its way, so it is asked again until the keyboard shows. */
    private fun showKeyboard(tries: Int = KEYBOARD_TRIES) {
        uiHandler.removeCallbacks(keyboardRetry)
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (!textInput.hasFocus()) {
            textInput.requestFocus()
            imm.restartInput(textInput)
        }
        imm.showSoftInput(textInput, 0)
        keyboardTries = tries - 1
        if (keyboardTries > 0) uiHandler.postDelayed(keyboardRetry, KEYBOARD_RETRY_MS)
    }

    private fun hideKeyboard() {
        uiHandler.removeCallbacks(keyboardRetry)
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(textInput.windowToken, 0)
        textInput.clearFocus()
    }

    override fun sendText(text: String) {
        activity.tapKey(KeyEvent.KEYCODE_T)
        uiHandler.postDelayed({ Games.link.command("type $text") }, 200)
        uiHandler.postDelayed({ activity.tapKey(KeyEvent.KEYCODE_ENTER) }, 400)
    }

    private fun typeText(text: String) {
        for (ch in text) {
            if (ch == '\n') {
                activity.tapKey(KeyEvent.KEYCODE_ENTER)
                continue
            }
            val events = keyMap.getEvents(charArrayOf(ch))
            if (events != null) {
                events.forEach { activity.dispatchKeyToGame(it) }
            } else {
                Games.link.command("type $ch")
            }
        }
    }
}
