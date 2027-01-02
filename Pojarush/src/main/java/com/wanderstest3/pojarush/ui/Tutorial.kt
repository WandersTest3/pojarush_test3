package com.wanderstest3.pojarush.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import kotlin.math.roundToInt

/** What the tutorial can point at. */
enum class Spot {
    Accounts, NavControls, Layouts, NavMouse, NavPacks, PackKinds, PackShaders, PackDownload, PackCatalog,
    NavGraphics, Graphics, NavNbt, NavMusic, NavInterface, Interface, NavOthers, NavHome, Report, Play,
}

private val pages = setOf(Spot.NavControls, Spot.NavPacks, Spot.NavGraphics, Spot.NavInterface, Spot.NavHome)

/** A step: the option it lights up, and whether the player has to tap it to go on. */
private class Lesson(val spot: Spot?, val title: Int, val text: Int, val tap: Boolean = false)

/** The guided tour of the launcher's first start. All but the option being taught is dark and
 * doesn't answer, until the last step. Whoever saw it to the end can see it again, and then a tap
 * anywhere goes on. */
object Tutorial {
    private const val PREFS = "pojarush_tutorial"
    private const val DONE = "done"
    private const val STEP = "step"
    private const val SEEN = "seen"
    private const val FOR_EVERYONE = "3.0.2"

    private val steps = listOf(
        Lesson(null, R.string.tut_welcome_t, R.string.tut_welcome),
        Lesson(Spot.Accounts, R.string.nav_accounts, R.string.tut_accounts),
        Lesson(Spot.NavControls, R.string.nav_controls, R.string.tut_controls, tap = true),
        Lesson(Spot.Layouts, R.string.nav_controls, R.string.tut_controls_page),
        Lesson(Spot.NavMouse, R.string.nav_mouse, R.string.tut_mouse),
        Lesson(Spot.NavPacks, R.string.nav_mods, R.string.tut_packs, tap = true),
        Lesson(Spot.PackKinds, R.string.nav_mods, R.string.tut_packs_kinds),
        Lesson(Spot.PackShaders, R.string.mods_tab_shaders, R.string.tut_packs_shaders, tap = true),
        Lesson(Spot.PackDownload, R.string.registry_tab_download, R.string.tut_packs_get, tap = true),
        Lesson(Spot.PackCatalog, R.string.registry_tab_download, R.string.tut_packs_catalog),
        Lesson(Spot.NavGraphics, R.string.nav_graphics, R.string.tut_graphics, tap = true),
        Lesson(Spot.Graphics, R.string.nav_graphics, R.string.tut_graphics_page),
        Lesson(Spot.NavNbt, R.string.nav_nbt, R.string.tut_nbt),
        Lesson(Spot.NavMusic, R.string.nav_music, R.string.tut_music),
        Lesson(Spot.NavInterface, R.string.interface_title, R.string.tut_interface, tap = true),
        Lesson(Spot.Interface, R.string.interface_title, R.string.tut_interface_page),
        Lesson(Spot.NavOthers, R.string.nav_others, R.string.tut_others),
        Lesson(Spot.NavHome, R.string.nav_home, R.string.tut_home, tap = true),
        Lesson(Spot.Report, R.string.report_button, R.string.tut_report),
        Lesson(Spot.Play, R.string.play, R.string.tut_play),
    )

    var active by mutableStateOf(false)
        private set
    /** The player saw it to the end before. */
    var again by mutableStateOf(false)
        private set
    private var index by mutableIntStateOf(0)
    internal val places = mutableStateMapOf<Spot, Rect>()
    internal val skips = HashMap<Spot, () -> Unit>()

    /** What the player has to tap now, or null. */
    internal val wanted: Spot? get() = if (active) steps[index].spot else null

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Before the first screen. The version that brought the tutorial shows it to everyone; after
     * it, whoever set the launcher up in an older version knows it already. */
    fun load(context: Context, setUpBefore: Boolean) {
        val prefs = prefs(context)
        if (!prefs.contains(DONE)) prefs.edit().putBoolean(DONE, setUpBefore && BuildConfig.VERSION_NAME != FOR_EVERYONE).apply()
        active = !prefs.getBoolean(DONE, false)
        again = prefs.getBoolean(SEEN, false)
        index = prefs.getInt(STEP, 0).coerceIn(steps.indices)
    }

    fun restart(context: Context) {
        index = 0
        active = true
        again = true
        prefs(context).edit().putBoolean(DONE, false).putBoolean(SEEN, true).putInt(STEP, 0).apply()
    }

    internal val step get() = index
    internal val count get() = steps.size
    internal val title get() = steps[index].title
    internal val text get() = steps[index].text
    internal val tap get() = steps[index].tap

    /** The side button whose page the step is on, which a start in the middle of the tour opens. */
    val page: Spot? get() = steps.take(index).lastOrNull { it.tap && it.spot in pages }?.spot

    /** On without tapping what the step shows. */
    internal fun skip(context: Context, from: Int) {
        if (!active || from != index) return
        if (tap) wanted?.let { skips[it]?.invoke() }
        next(context, from)
    }

    internal fun next(context: Context, from: Int) {
        if (!active || from != index) return
        if (index == steps.lastIndex) {
            active = false
            prefs(context).edit().putBoolean(DONE, true).putBoolean(SEEN, true).remove(STEP).apply()
        } else {
            index++
            prefs(context).edit().putInt(STEP, index).apply()
        }
    }
}

/** Marks an option the tutorial teaches. It reports where the option is, scrolls to it when its
 * step comes and, in a step that asks for it, goes on once it is tapped. [skipped] does what the
 * tap would have when the player goes on without it. */
fun Modifier.tutorialSpot(spot: Spot, skipped: (() -> Unit)? = null): Modifier = composed {
    if (!Tutorial.active) return@composed Modifier
    val context = LocalContext.current
    val requester = remember { BringIntoViewRequester() }
    val current = Tutorial.wanted == spot
    LaunchedEffect(current) { if (current) runCatching { requester.bringIntoView() } }
    val skip by androidx.compose.runtime.rememberUpdatedState(skipped)
    androidx.compose.runtime.DisposableEffect(spot) {
        Tutorial.skips[spot] = { skip?.invoke() }
        onDispose {
            Tutorial.places.remove(spot)
            Tutorial.skips.remove(spot)
        }
    }
    Modifier
        .bringIntoViewRequester(requester)
        .onGloballyPositioned { at: LayoutCoordinates -> Tutorial.places[spot] = at.boundsInRoot() }
        .pointerInput(spot) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val from = Tutorial.step
                if (Tutorial.wanted != spot || !Tutorial.tap) return@awaitEachGesture
                var tapped = true
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) tapped = false
                    if (!change.pressed) break
                }
                if (tapped) Tutorial.next(context, from)
            }
        }
}

private val Shade = Color.Black.copy(alpha = 0.84f)

/** Over the whole launcher while the tutorial runs. */
@Composable
fun TutorialOverlay() {
    if (!Tutorial.active) return
    val context = LocalContext.current
    val density = LocalDensity.current
    BackHandler {}
    val step = Tutorial.step
    var origin by remember { mutableStateOf(Offset.Zero) }
    val spot = Tutorial.wanted
    val place = spot?.let { Tutorial.places[it] }?.takeIf { it.width > 0f && it.height > 0f }
    // An option that isn't on the screen can't be tapped: the step then goes on by its button.
    var lost by remember(step) { mutableStateOf(false) }
    LaunchedEffect(step, place == null) {
        lost = false
        if (spot != null && place == null) {
            kotlinx.coroutines.delay(1500)
            lost = true
        }
    }
    val margin = with(density) { 5.dp.toPx() }
    val hole = place?.let { Rect(it.left - origin.x - margin, it.top - origin.y - margin, it.right - origin.x + margin, it.bottom - origin.y + margin) }
    val accent = UiPrefs.accent
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        Canvas(Modifier.fillMaxSize()) {
            val path = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                hole?.let { addRoundRect(RoundRect(it, CornerRadius(14.dp.toPx()))) }
            }
            drawPath(path, Shade)
            hole?.let {
                drawRoundRect(accent, it.topLeft, it.size, CornerRadius(14.dp.toPx()), style = Stroke(3.dp.toPx()))
            }
        }
        val skip: (() -> Unit)? = if (Tutorial.again) ({ Tutorial.skip(context, step) }) else null
        Blockers(if (Tutorial.tap && skip == null) hole else null, skip)
        Beside(hole) {
            Card(step, canGoOn = !Tutorial.tap || lost, skip) { Tutorial.next(context, step) }
        }
    }
}

/** Takes every touch outside [hole]; all of them without one. A tap does [onTap]. */
@Composable
private fun Blockers(hole: Rect?, onTap: (() -> Unit)?) {
    Layout(content = { repeat(if (hole == null) 1 else 4) { Box(Modifier.taking(onTap)) } }, modifier = Modifier.fillMaxSize()) { parts, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val areas = if (hole == null) listOf(Rect(0f, 0f, w.toFloat(), h.toFloat())) else {
            val l = hole.left.coerceIn(0f, w.toFloat())
            val r = hole.right.coerceIn(l, w.toFloat())
            val t = hole.top.coerceIn(0f, h.toFloat())
            val b = hole.bottom.coerceIn(t, h.toFloat())
            listOf(Rect(0f, 0f, w.toFloat(), t), Rect(0f, b, w.toFloat(), h.toFloat()), Rect(0f, t, l, b), Rect(r, t, w.toFloat(), b))
        }
        val placed = parts.zip(areas).map { (part, area) ->
            part.measure(Constraints.fixed(area.width.roundToInt(), area.height.roundToInt())) to area
        }
        layout(w, h) { placed.forEach { (part, area) -> part.place(area.left.roundToInt(), area.top.roundToInt()) } }
    }
}

private fun Modifier.taking(onTap: (() -> Unit)? = null) = composed {
    val tap by androidx.compose.runtime.rememberUpdatedState(onTap)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false).also { it.consume() }
            var still = true
            while (true) {
                val changes = awaitPointerEvent().changes
                changes.forEach {
                    if ((it.position - down.position).getDistance() > viewConfiguration.touchSlop) still = false
                    it.consume()
                }
                if (changes.none { it.pressed }) break
            }
            if (still) tap?.invoke()
        }
    }
}

/** Puts the card on the side of [hole] with the most room, or in the middle without one; over
 * the hole's lower end when it leaves no room around it. */
@Composable
private fun Beside(hole: Rect?, content: @Composable () -> Unit) {
    Layout(content = { Box { content() } }, modifier = Modifier.fillMaxSize()) { parts, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val gap = 12.dp.roundToPx()
        val wide = minOf(360.dp.roundToPx(), w - 2 * gap).coerceAtLeast(0)
        val least = minOf(230.dp.roundToPx(), wide)
        val tall = (h - 2 * gap).coerceAtLeast(0)
        if (hole == null) {
            val card = parts.first().measure(Constraints(maxWidth = wide, maxHeight = tall))
            return@Layout layout(w, h) { card.place((w - card.width) / 2, (h - card.height) / 2) }
        }
        val left = hole.left.roundToInt() - 2 * gap
        val right = w - hole.right.roundToInt() - 2 * gap
        val side = maxOf(left, right)
        if (side >= least) {
            val card = parts.first().measure(Constraints(maxWidth = minOf(wide, side), maxHeight = tall))
            val x = if (right >= left) hole.right.roundToInt() + gap else hole.left.roundToInt() - gap - card.width
            val y = (hole.center.y.roundToInt() - card.height / 2).coerceIn(gap, (h - gap - card.height).coerceAtLeast(gap))
            return@Layout layout(w, h) { card.place(x, y) }
        }
        val card = parts.first().measure(Constraints(maxWidth = wide, maxHeight = tall))
        val above = hole.top.roundToInt() - gap
        val below = h - hole.bottom.roundToInt() - gap
        val x = (hole.center.x.roundToInt() - card.width / 2).coerceIn(gap, (w - gap - card.width).coerceAtLeast(gap))
        val y = if (below >= above) hole.bottom.roundToInt() + gap else hole.top.roundToInt() - gap - card.height
        layout(w, h) { card.place(x, y.coerceIn(gap, (h - gap - card.height).coerceAtLeast(gap))) }
    }
}

@Composable
private fun Card(step: Int, canGoOn: Boolean, skip: (() -> Unit)?, onNext: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.clip(shape).background(Color(0xFF15101C)).border(1.5.dp, UiPrefs.accent, shape).taking(skip)
            .verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(Tutorial.title), Modifier.weight(1f), color = AccentText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("${step + 1}/${Tutorial.count}", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
        }
        val ready = remember { HorizonManager.isSupported() && HorizonManager.isPrepared() }
        Text(
            when (val text = Tutorial.text) {
                R.string.tut_welcome -> stringResource(if (ready) R.string.tut_welcome_ready else text)
                R.string.tut_packs_catalog -> stringResource(text, stringResource(R.string.registry_install))
                else -> stringResource(text)
            },
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
        val state by HorizonManager.state.collectAsStateWithLifecycle()
        (state as? HorizonManager.State.Running)?.let { running ->
            val done = running.progress
            if (done != null) {
                Text(stringResource(R.string.tut_download, (done * 100).roundToInt()), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                LinearProgressIndicator(progress = { done }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        if (skip != null) {
            Text("👆 " + stringResource(R.string.tut_tap_anywhere), color = AccentText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        } else if (canGoOn) {
            Button(onClick = onNext, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(if (step == Tutorial.count - 1) R.string.tut_finish else R.string.tut_next), fontWeight = FontWeight.Bold)
            }
        } else {
            Text("👆 " + stringResource(R.string.tut_tap), color = AccentText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
    }
}
