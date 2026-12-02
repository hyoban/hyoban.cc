package cc.hyoban.moments.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import cc.hyoban.moments.ui.components.LocalReducedMotion
import cc.hyoban.moments.ui.theme.Springs
import cc.hyoban.moments.ui.theme.SpringToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import cc.hyoban.moments.ui.components.PredictiveBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A design spring as Compose's. */
private fun SpringToken.spec(): AnimationSpec<Float> = spring(dampingRatio, stiffness)

// The glass's springs, the design's (motion.json): after iOS 27's tab bar, some bounce.
internal val PRESS = Springs.glassPress.spec()
private val LIFT = Springs.glassLift.spec()
private val TRAVEL = Springs.glassTravel.spec()
/** Under a finger, and the bar pulled after it, stepped each frame. */
private val FOLLOW_STIFFNESS = Springs.glassFollow.stiffness
private val FOLLOW_DAMPING = Springs.glassFollow.dampingRatio
internal val TRACK_STIFFNESS = Springs.glassTrack.stiffness
private val JELLY_STIFFNESS = Springs.glassJelly.stiffness
private val JELLY_DAMPING = Springs.glassJelly.dampingRatio
private val GLOW_IN = Springs.glassGlowIn.spec()
private val GLOW_OUT = Springs.glassGlowOut.spec()
/** A finger that has not moved for this long has stopped. */
private const val STOPPED_NS = 80_000_000L
private val MENU_OPEN = Springs.glassMenuOpen.spec()
private val MENU_CLOSE = Springs.glassMenuClose.spec()
/** A menu row rising into place. */
private val ROW = Springs.glassMenuRow.spec()
/** The rows rise one after another from the one nearest the bar, each fading in as it does. */
internal const val ROW_RISE = 14f
private const val ROW_RISE_START_MS = 45L
private const val ROW_RISE_STAGGER_MS = 32L
private const val ROW_FADE_MS = 160
private val ROW_FADE_EASING = CubicBezierEasing(0f, 0f, 0.58f, 1f)
/** How fast the indicator follows the finger from row to row, and fades, as time constants in seconds: no bounce. */
private const val INDICATOR_FOLLOW = 0.05f
private const val INDICATOR_FADE = 0.08f
/** The lens it began as turns into the grey indicator by this much of the glass's growth. */
internal const val LENS_TO_GREY = 0.35f
/** How long after the bar first shows its shader is made, off the main thread. */
private const val SHADER_WARM_DELAY_MS = 1_500L
/** How far a back gesture folds the menu toward the bar before it is let go. */
private const val BACK_FOLD = 0.35f
private const val PINCH_OPEN = 0.20f
private const val PINCH_CLOSE = 0.18f
private val PINCH_OPEN_STIFFNESS = Springs.glassMenuPinchOpen.stiffness
private val PINCH_CLOSE_STIFFNESS = Springs.glassMenuPinchClose.stiffness

/**
 * What the bar and its menu share: where the selection or lens is, how far it is lifted and
 * stretched, how far the bar is swollen and pulled, the light a press sheds, and how far the
 * glass has grown into the menu.
 */
@Stable
internal class GlassTabBarState(private val scope: CoroutineScope, private val density: Density) {
    var geometry by mutableStateOf<BarGeometry?>(null)
    /** The bar's bounds in the window, as laid out, before a press swells it. */
    var bar by mutableStateOf(Rect.Zero)
    /** Where the bar's touches are measured from in the window: the bar less its hit slop. */
    var touchOrigin = Offset.Zero
    /** Whether the menu, down a rail, grows towards the left. */
    var menuLeft by mutableStateOf(false)
    var rows by mutableIntStateOf(0)
    /** A menu row's height in dp, taller as the text is made larger. */
    var rowHeight by mutableFloatStateOf(GlassBar.MENU_ROW)
    var reduced = false

    /**
     * Where the selection or lens is, in slots from the first: whole on a slot, between them while
     * it moves. Kept in slots rather than px so the bar can change its length under it.
     */
    val slot = Animatable(0f)
    /** Its middle along the bar, in px. */
    val center: Float
        get() {
            val g = geometry ?: return 0f
            return g.center(0) + g.stride * slot.value
        }
    val lift = Animatable(0f)
    /** How far a press swells the bar, 0 to 1, and how far the bar is pulled past an end, in px along it. */
    val swell = Animatable(0f)
    val pull = Animatable(0f)
    var stretch by mutableFloatStateOf(0f)
        private set
    private var stretchVelocity = 0f
    private var lastVelocity = 0f
    /** The light a press sheds: how strong, how far it has spread as it fades, and where, in the bar's px. */
    val glow = Animatable(0f)
    val glowSpread = Animatable(0f)
    var glowAt by mutableStateOf(Offset.Zero)
    /** Whether a finger holds the lens, or it is on its way to land: the selection is not moved under it. */
    var engaged by mutableStateOf(false)
        private set
    private var placed = false
    private var follow: Job? = null
    private var settling: Job? = null

    val open = Animatable(0f)
    val pinch = Animatable(0f)
    var menuOpen by mutableStateOf(false)
        private set
    /** The row a finger is on, or -1. */
    var highlighted by mutableIntStateOf(-1)
    /** Pulses as the chosen tab is tapped again. */
    val pulse = Animatable(0f)
    /** What picking a row does, which the menu sets. */
    var pick: ((Int) -> Unit)? = null

    private fun px(dp: Float) = dp * density.density

    /** Rests the selection on [index], travelling to it unless it is held or has not been placed yet. */
    fun rest(index: Int) {
        if (geometry == null || engaged) return
        val target = index.toFloat()
        if (!placed || reduced) {
            placed = true
            scope.launch { slot.snapTo(target) }
        } else if (slot.targetValue != target || !slot.isRunning) {
            scope.launch { slot.animateTo(target, TRAVEL) }
        }
    }

    /** A finger comes down at [at], in the bar's px: the bar swells, and the light comes on under it. */
    fun press(at: Offset) {
        settling?.cancel()
        glowAt = at
        scope.launch { if (reduced) swell.snapTo(1f) else swell.animateTo(1f, PRESS) }
        scope.launch {
            glowSpread.snapTo(0f)
            if (reduced) glow.snapTo(1f) else glow.animateTo(1f, GLOW_IN)
        }
    }

    /**
     * Lifts the lens, which travels to [index]. A finger that came down on the lens, at [main],
     * keeps where on it it took hold once it drags; one that came down elsewhere has the lens fly
     * under it.
     */
    fun liftAt(index: Int, main: Float, onLens: Boolean) {
        grab = if (onLens) slot.value - (geometry?.positionOf(main) ?: 0f) else 0f
        engaged = true
        dragging = false
        follow?.cancel()
        scope.launch { if (reduced) lift.snapTo(1f) else lift.animateTo(1f, LIFT) }
        if (!onLens) follow = scope.launch { if (reduced) slot.snapTo(index.toFloat()) else slot.animateTo(index.toFloat(), TRAVEL) }
    }

    /** Where the finger is, in slots, how far the bar pulls, and how fast the lens follows it, in slots a second. */
    private var dragTarget = 0f
    private var pullTarget = 0f
    private var dragVelocity = 0f
    private var pullVelocity = 0f
    private var dragging = false
    /** How far the lens stays from the finger, in slots: where it was taken hold of. */
    private var grab = 0f
    private var movedAt = 0L

    /**
     * Where the lens heads for a finger at [x], in slots: held back past either end, and onto a
     * slot the finger has stopped close to.
     */
    private fun lensTarget(x: Float, stopped: Boolean): Float {
        val g = geometry ?: return x
        val last = g.count - 1
        if (x < 0f || x > last) return overdragged(x, last)
        if (!stopped) return x
        val nearest = round(x)
        return if (abs(nearest - x) < GlassBar.SNAP_REACH) nearest else x
    }

    /**
     * Follows a finger at [at], in the bar's px. One loop runs for the whole drag, stepping a
     * spring toward wherever the finger is each frame: an animation started on every touch event
     * would be replaced before it drew a frame, and the lens would only move once the finger let go.
     */
    fun follow(at: Offset) {
        val g = geometry ?: return
        val main = if (g.vertical) at.y else at.x
        glowAt = at
        dragTarget = g.positionOf(main) + grab
        // Past either end the bar pulls after the finger.
        val overshoot = main - main.coerceIn(0f, g.length)
        pullTarget = rubberBand(overshoot, g.thickness * GlassBar.PULL_LIMIT)
        movedAt = System.nanoTime()
        if (dragging) return
        dragging = true
        dragVelocity = slot.velocity
        pullVelocity = 0f
        follow?.cancel()
        follow = scope.launch {
            var position = slot.value
            var pulled = pull.value
            var last = withFrameNanos { it }
            while (dragging) {
                val now = withFrameNanos { it }
                val target = lensTarget(dragTarget, stopped = System.nanoTime() - movedAt > STOPPED_NS)
                if (reduced) {
                    position = target
                    pulled = pullTarget
                    dragVelocity = 0f
                } else {
                    var remaining = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                    val omega = sqrt(FOLLOW_STIFFNESS)
                    val pullOmega = sqrt(TRACK_STIFFNESS)
                    while (remaining > 0f) {
                        val dt = min(remaining, 1f / 480f)
                        dragVelocity += (-FOLLOW_STIFFNESS * (position - target) - 2f * FOLLOW_DAMPING * omega * dragVelocity) * dt
                        position += dragVelocity * dt
                        pullVelocity += (-TRACK_STIFFNESS * (pulled - pullTarget) - 2f * pullOmega * pullVelocity) * dt
                        pulled += pullVelocity * dt
                        remaining -= dt
                    }
                }
                last = now
                slot.snapTo(position)
                pull.snapTo(pulled)
            }
        }
    }

    /** The tab the lens is over: what letting go chooses. */
    fun aimedSlot(): Int {
        val g = geometry ?: return 0
        return round(lensTarget(dragTarget, stopped = false)).toInt().coerceIn(0, g.count - 1)
    }

    /** Where a flick let go moving [velocity] px a second carries the lens. */
    fun flungSlot(velocity: Float): Int {
        val g = geometry ?: return 0
        val slots = if (g.stride > 0f) velocity / g.stride else 0f
        return flungTo(slot.value, slots, aimedSlot(), g.count - 1)
    }

    /** How fast the lens is moving now, in slots a second. */
    private val slotVelocity: Float get() = if (dragging) dragVelocity else slot.velocity

    /** The finger lets go: the bar lets its pull go and the light spreads as it fades. */
    private fun letGo() {
        scope.launch { if (reduced) pull.snapTo(0f) else pull.animateTo(0f, PRESS) }
        scope.launch { if (reduced) glow.snapTo(0f) else glow.animateTo(0f, GLOW_OUT) }
        scope.launch { if (reduced) glowSpread.snapTo(1f) else glowSpread.animateTo(1f, GLOW_OUT) }
        // A tap lets go before the swell has risen: it rises all the way first.
        settling?.cancel()
        settling = scope.launch {
            withTimeoutOrNull(600) { snapshotFlow { swell.value >= GlassBar.LIFT_SNAP }.first { it } }
            if (reduced) swell.snapTo(0f) else swell.animateTo(0f, PRESS)
        }
    }

    /**
     * Flies on to [index] and lands there, [onLanding] as it comes down: it stays lifted until it
     * has risen all the way and arrived, as the iOS lens does, even after a tap.
     */
    fun drop(index: Int, onLanding: (() -> Unit)? = null) {
        val target = index.toFloat()
        val velocity = slotVelocity
        dragging = false
        letGo()
        follow?.cancel()
        follow = scope.launch {
            val flight = launch { if (reduced) slot.snapTo(target) else slot.animateTo(target, TRAVEL, initialVelocity = velocity) }
            withTimeoutOrNull(900) {
                snapshotFlow { lift.value >= GlassBar.LIFT_SNAP && abs(slot.value - target) <= GlassBar.LIFT_RELEASE }.first { it }
            }
            onLanding?.invoke()
            if (reduced) lift.snapTo(0f) else lift.animateTo(0f, LIFT)
            flight.join()
            engaged = false
        }
    }

    /** Takes the lens away at once, the selection where [index] is. */
    fun dismiss(index: Int) {
        dragging = false
        letGo()
        follow?.cancel()
        scope.launch {
            lift.snapTo(0f)
            slot.snapTo(index.toFloat())
            engaged = false
        }
    }

    fun pulseSelection() {
        letGo()
        if (reduced) return
        scope.launch {
            pulse.snapTo(1f)
            pulse.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 500f))
        }
    }

    /** Steps the lens's stretch by [seconds] toward what its speed and braking ask. */
    fun stepStretch(seconds: Float) {
        val dt0 = seconds.coerceIn(1e-4f, 0.05f)
        val velocity = slotVelocity
        val acceleration = (velocity - lastVelocity) / dt0
        lastVelocity = velocity
        val target = if (reduced) 0f else jellyTarget(velocity, acceleration)
        val omega = sqrt(JELLY_STIFFNESS)
        var remaining = dt0
        while (remaining > 0f) {
            val dt = min(remaining, 1f / 480f)
            stretchVelocity += (-JELLY_STIFFNESS * (stretch - target) - 2f * JELLY_DAMPING * omega * stretchVelocity) * dt
            stretch += stretchVelocity * dt
            remaining -= dt
        }
        if (abs(target) < 1e-4f && abs(stretch) < 3e-3f && abs(stretchVelocity) < 0.01f) {
            stretch = 0f
            stretchVelocity = 0f
        }
    }

    val stretching: Boolean get() = slot.isRunning || dragging || stretch != 0f

    /** The bar's transform under a press and a pull: its scale along and across it, and how far it moves along. */
    fun barScale(g: BarGeometry): Pair<Float, Float> {
        val swollen = 1f + swell.value * g.swellShare
        val pulled = 1f + abs(pull.value) / g.length * GlassBar.PULL_STRETCH
        return swollen * pulled to swollen
    }

    /**
     * The menu's indicator: the row it points at, eased toward [indicatorTarget] each frame
     * (between rows while it moves), and how much of it shows. It may begin as the lens, at
     * [carriedFrom] in the window, and after a pick it flies back into the bar's selection, at
     * [closingInto]; both follow the glass's own growth rather than a clock of their own.
     */
    var indicatorRow by mutableFloatStateOf(0f)
        private set
    var indicatorShow by mutableFloatStateOf(0f)
        private set
    private var indicatorTarget = 0f
    private var indicatorShowTarget = 0f
    var carriedFrom by mutableStateOf<Rect?>(null)
        private set
    var closingInto by mutableStateOf<Rect?>(null)
        private set
    /** The row of the page shown, or -1 when the page shown is not the menu's. */
    var chosenRow = -1

    /** Each row's rise as the menu opens: how far it still lies below its place (1 to 0), and how much of it shows. */
    var rowDrops: List<Animatable<Float, AnimationVector1D>> = emptyList()
        private set
    var rowShows: List<Animatable<Float, AnimationVector1D>> = emptyList()
        private set
    private var rising: Job? = null

    /** Whether the menu's layer is in sight: open, or folding back. */
    val menuShown: Boolean get() = menuOpen || open.value > 0.001f

    /** The system's back gesture while the menu is open, which folds it part way under the finger. */
    var back: PredictiveBack? = null
    /** How much of the gesture's fold the menu keeps as it closes: let go, it folds on from there. */
    private var foldKept by mutableFloatStateOf(1f)

    /** How far the glass has grown into the menu, the back gesture's fold taken off. */
    val grown: Float
        get() {
            val fold = if (menuOpen) 1f - BACK_FOLD * (back?.progress ?: 0f) else foldKept
            return open.value * fold
        }

    /** Steps the indicator by [seconds] toward its row and its showing, without bouncing. */
    fun stepIndicator(seconds: Float) {
        if (reduced) {
            indicatorRow = indicatorTarget
            indicatorShow = indicatorShowTarget
            return
        }
        val dt = seconds.coerceIn(0f, 0.05f)
        indicatorRow += (indicatorTarget - indicatorRow) * (1f - exp(-dt / INDICATOR_FOLLOW))
        indicatorShow += (indicatorShowTarget - indicatorShow) * (1f - exp(-dt / INDICATOR_FADE))
    }

    /** The lens in the window as it is drawn now, with the bar's swell and pull. */
    fun lensInWindow(): Rect {
        val g = geometry ?: return Rect.Zero
        val local = lensRect(this, g, bar.width, bar.height)
        val (along, across) = barScale(g)
        val sx = if (g.vertical) across else along
        val sy = if (g.vertical) along else across
        val tx = if (g.vertical) 0f else pull.value
        val ty = if (g.vertical) pull.value else 0f
        val cx = bar.width / 2f
        val cy = bar.height / 2f
        return Rect(
            bar.left + cx + (local.left - cx) * sx + tx, bar.top + cy + (local.top - cy) * sy + ty,
            bar.left + cx + (local.right - cx) * sx + tx, bar.top + cy + (local.bottom - cy) * sy + ty,
        )
    }

    /** The selection resting on slot [index], in the window. */
    fun restInWindow(index: Int): Rect {
        val g = geometry ?: return Rect.Zero
        val c = g.center(index)
        val local = if (g.vertical) Rect(bar.width / 2f - g.restCross / 2f, c - g.restMain / 2f, bar.width / 2f + g.restCross / 2f, c + g.restMain / 2f)
        else Rect(c - g.restMain / 2f, bar.height / 2f - g.restCross / 2f, c + g.restMain / 2f, bar.height / 2f + g.restCross / 2f)
        return local.translate(bar.topLeft)
    }

    /** Row [index], fractional while the indicator moves, in the window. */
    fun rowInWindow(index: Float): Rect {
        val m = menuRect()
        val pad = px(GlassBar.MENU_PADDING)
        val row = px(rowHeight)
        return Rect(m.left + pad, m.top + pad + index * row, m.right - pad, m.top + pad + (index + 1) * row)
    }

    /** Makes a drop and a showing for each of [count] rows, at rest in their places. */
    fun ensureRows(count: Int) {
        if (rowDrops.size == count) return
        rowDrops = List(count) { Animatable(0f) }
        rowShows = List(count) { Animatable(1f) }
    }

    /** The rows rise into place one after another, from the one nearest the bar up. */
    private fun riseRows() {
        rising?.cancel()
        val drops = rowDrops
        val shows = rowShows
        rising = scope.launch {
            drops.forEach { it.snapTo(if (reduced) 0f else 1f) }
            shows.forEach { it.snapTo(if (reduced) 1f else 0f) }
            if (reduced) return@launch
            drops.indices.forEach { index ->
                val order = drops.size - 1 - index
                launch {
                    delay(ROW_RISE_START_MS + ROW_RISE_STAGGER_MS * order)
                    launch { drops[index].animateTo(0f, ROW) }
                    shows[index].animateTo(1f, tween(ROW_FADE_MS, easing = ROW_FADE_EASING))
                }
            }
        }
    }

    /**
     * Opens the menu: from a tap, its indicator on the page shown; from the lens dragged there
     * ([lens], in the window), the lens turns into the indicator on the row nearest the bar.
     */
    fun openMenu(lens: Rect? = null) {
        if (menuOpen || rows == 0) return
        foldKept = 1f
        menuOpen = true
        closingInto = null
        letGo()
        scope.launch {
            if (reduced) open.snapTo(1f) else open.animateTo(1f, MENU_OPEN)
        }
        strike(PINCH_OPEN, PINCH_OPEN_STIFFNESS)
        riseRows()
        val row = if (lens != null) rows - 1 else chosenRow
        highlighted = if (lens != null) row else -1
        carriedFrom = lens
        indicatorTarget = row.coerceAtLeast(0).toFloat()
        indicatorRow = indicatorTarget
        indicatorShowTarget = if (row >= 0) 1f else 0f
        indicatorShow = indicatorShowTarget
    }

    /**
     * Points the indicator at [row] under a finger, or, with -1, at nothing; [lifted] the finger
     * let go without picking, the indicator goes back to the page shown.
     */
    fun point(row: Int, lifted: Boolean = false) {
        highlighted = if (lifted) -1 else row
        val to = if (lifted) chosenRow else row
        if (to >= 0) indicatorTarget = to.toFloat()
        indicatorShowTarget = if (to >= 0) 1f else 0f
    }

    /**
     * Folds the menu back into the bar. With [into], the row picked, its indicator flies back
     * into the bar's last slot, whose page that row is, and becomes the selection there.
     */
    fun closeMenu(into: Int = -1) {
        if (!menuOpen) return
        foldKept = 1f - BACK_FOLD * (back?.progress ?: 0f)
        menuOpen = false
        highlighted = -1
        carriedFrom = null
        val g = geometry
        if (into >= 0 && g != null) {
            indicatorTarget = into.toFloat()
            indicatorRow = indicatorTarget
            indicatorShowTarget = 1f
            indicatorShow = 1f
            closingInto = restInWindow(g.count - 1)
            // The bar comes back with its selection already where the indicator lands.
            scope.launch { slot.snapTo((g.count - 1).toFloat()) }
        }
        scope.launch { if (reduced) open.snapTo(0f) else open.animateTo(0f, MENU_CLOSE) }
        strike(PINCH_CLOSE * max(0f, 1f - pinch.value / PINCH_CLOSE), PINCH_CLOSE_STIFFNESS)
    }

    /** Takes the menu away at once: the bar it folds into is going, or a press wants it now. */
    fun dismissMenu() {
        menuOpen = false
        highlighted = -1
        carriedFrom = null
        closingInto = null
        indicatorShowTarget = 0f
        indicatorShow = 0f
        rising?.cancel()
        scope.launch {
            open.snapTo(0f)
            pinch.snapTo(0f)
        }
    }

    /** Draws the glass in along the bar at once and lets it out smoothly: a struck critically damped spring peaks at its velocity over (omega e). */
    private fun strike(peakShare: Float, stiffness: Float) {
        if (reduced || peakShare <= 0f) return
        val omega = sqrt(stiffness)
        scope.launch {
            pinch.animateTo(0f, spring(dampingRatio = 1f, stiffness = stiffness), initialVelocity = max(pinch.velocity, peakShare * omega * E.toFloat()))
        }
    }

    /** The menu, grown out of the bar, in the window. */
    fun menuRect(): Rect {
        val b = bar
        val height = rows * px(rowHeight) + px(GlassBar.MENU_PADDING) * 2
        val g = geometry
        return if (g?.vertical == true) {
            val width = px(GlassBar.MENU_MIN_WIDTH)
            if (menuLeft) Rect(b.right - width, b.bottom - height, b.right, b.bottom) else Rect(b.left, b.bottom - height, b.left + width, b.bottom)
        } else {
            val width = max(b.width, px(GlassBar.MENU_MIN_WIDTH))
            Rect(b.center.x - width / 2f, b.bottom - height, b.center.x + width / 2f, b.bottom)
        }
    }

    /** The row at [p] in the window, or -1: a finger a little to either side still picks. */
    fun rowAt(p: Offset): Int {
        if (rows <= 0) return -1
        val menu = menuRect()
        val slack = px(GlassBar.ROW_SLACK)
        if (p.x < menu.left - slack || p.x > menu.right + slack || p.y < menu.top || p.y > menu.bottom) return -1
        val along = p.y - menu.top - px(GlassBar.MENU_PADDING)
        return floor(along / px(rowHeight)).toInt().coerceIn(0, rows - 1)
    }
}

@Composable
internal fun rememberGlassTabBarState(): GlassTabBarState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val state = remember(scope, density) { GlassTabBarState(scope, density) }
    state.reduced = LocalReducedMotion.current
    // The glass's shader made in the background once the app has settled, rather than as the
    // first press lifts the lens.
    LaunchedEffect(Unit) {
        delay(SHADER_WARM_DELAY_MS)
        withContext(Dispatchers.Default) { refractionShaders }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.menuShown }.collect { shown ->
            if (!shown) return@collect
            var last = withFrameNanos { it }
            while (state.menuShown) {
                val now = withFrameNanos { it }
                state.stepIndicator((now - last) / 1e9f)
                last = now
            }
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.stretching }.collect { moving ->
            if (!moving) return@collect
            var last = withFrameNanos { it }
            while (state.stretching) {
                val now = withFrameNanos { it }
                state.stepStretch((now - last) / 1e9f)
                last = now
            }
        }
    }
    return state
}
