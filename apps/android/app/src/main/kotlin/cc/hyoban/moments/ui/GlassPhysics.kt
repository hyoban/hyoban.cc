package cc.hyoban.moments.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sign

/** The bar's measures, in dp, and its motion's, after the iOS tab bar. */
internal object GlassBar {
    const val THICKNESS = 62f
    const val INSET = 4f
    /** A slot along the bar, and the spacing of slots, which overlap as the system bar's do. */
    const val ITEM = 76f
    const val STRIDE = 68f
    /** Down a rail, where the slots stand on their ends. */
    const val RAIL_ITEM = 60f
    const val RAIL_STRIDE = 56f
    const val GLYPH = 24f
    /** How far the bar stands above the screen's foot, the system's navigation included, unless that is taller. */
    const val FOOT = 21f
    /** How far a touch that misses the bar still reaches it, on every side. */
    const val HIT_SLOP = 8f
    /** How far the lens grows past the platter on each side as it lifts. */
    const val LENS_GROWTH = 8f
    /** How much larger the icons under a lifted lens are drawn. */
    const val LENS_MAGNIFY = 0.16f
    /** A press swells the bar by this share of its length, at most [MAX_PRESS_GROWTH] dp. */
    const val PRESS_GROWTH = 0.25f
    const val MAX_PRESS_GROWTH = 16f
    /** The lens may be dragged this far past either end, in slots, against a rubber band. */
    const val OVERDRAG = 0.35f
    /** The bar pulls after a finger past its ends at most this share of its thickness, and stretches half that. */
    const val PULL_LIMIT = 7f / 32f
    const val PULL_STRETCH = 0.5f
    /** A flick is carried on as far as it would go in this long, at most one tab past the finger's. */
    const val FLING_PROJECTION = 0.1f
    /** The lens stretches up to this share as it speeds (in slots a second) and squashes as it brakes. */
    const val JELLY_SPEED = 3f
    const val JELLY_STRETCH = 0.2f
    const val JELLY_BRAKE = 25f
    const val JELLY_SQUASH = 0.15f
    const val JELLY_ASPECT = 1.4f
    /** Let go, the lens comes down once it has risen this far and is this near its tab, in slots. */
    const val LIFT_SNAP = 0.975f
    const val LIFT_RELEASE = 0.04f
    /** The light a press sheds from the finger: its reach, how much it spreads as it fades, its strength and the share washed over the whole bar. */
    const val GLOW_REACH = 28f
    const val GLOW_GROWTH = 3f
    const val GLOW_PEAK = 0.06f
    const val GLOW_WASH = 0.7f
    const val MENU_ROW = 48f
    /** The part of a menu row that is its label's line, which grows with the font scale. */
    const val MENU_ROW_TEXT = 24f
    const val MENU_PADDING = 8f
    const val MENU_CORNER = 28f
    const val MENU_MIN_WIDTH = 220f
    const val ROW_ICON_X = 14f
    const val ROW_LABEL_X = 50f
    const val MORPH_BLUR = 12f
    const val MENU_REACH = 20f
    const val MENU_DWELL_MS = 300L
    const val DWELL_SLOP = 8f
    const val ROW_SLACK = 24f
    /** The last slot's double chevron, after Comma's 14 × 20 drawn at 0.58 and 42 % beside its glyph. */
    const val CHEVRON = 9f
    const val CHEVRON_GAP = 2f
    const val CHEVRON_SCALE = 0.58f
    const val CHEVRON_ALPHA = 0.42f
    const val DOT = 7f
    const val DOT_REACH = 11f
    const val RESELECT_TAP_MS = 180L
    /** How near a slot, in slots, a stopped finger lets the lens rest on it. */
    const val SNAP_REACH = 0.15f
    /** Room around a layer a render effect draws in, for the lens that stands out of the bar. */
    const val EFFECT_ROOM = 24f
}

/**
 * Where the slots lie along a bar of [count] slots, in px from its leading end; [vertical] down a
 * rail. Given less room than its full length, [maxLength], the slots overlap more, and past a
 * fifth of their width they narrow too.
 */
internal class BarGeometry(val count: Int, val vertical: Boolean, density: Float, maxLength: Float = Float.MAX_VALUE) {
    val thickness = GlassBar.THICKNESS * density
    val inset = GlassBar.INSET * density
    private val fullItem = (if (vertical) GlassBar.RAIL_ITEM else GlassBar.ITEM) * density
    private val fullStride = (if (vertical) GlassBar.RAIL_STRIDE else GlassBar.STRIDE) * density
    private val gaps = max(count - 1, 0)
    val length = min(inset * 2 + fullStride * gaps + fullItem, max(maxLength, inset * 2 + GlassBar.GLYPH * 2 * density * count))
    val item: Float
    val stride: Float

    init {
        val room = length - inset * 2
        val stretched = if (gaps > 0) (room - fullItem) / gaps else 0f
        if (gaps == 0 || stretched >= fullItem * 0.8f) {
            item = min(fullItem, room)
            stride = if (gaps > 0) min(fullStride, stretched) else 0f
        } else {
            item = room / (1f + 0.8f * gaps)
            stride = item * 0.8f
        }
    }
    val restMain = item
    val restCross = thickness - inset * 2
    val lensGrowth = GlassBar.LENS_GROWTH * 2 * density
    /** How much a full press swells the bar. */
    val swellShare = min(GlassBar.PRESS_GROWTH, GlassBar.MAX_PRESS_GROWTH * density / length)

    fun center(index: Int): Float = inset + stride * index + item / 2f

    /** A place along the bar in slots: whole at their middles. */
    fun positionOf(main: Float): Float = if (stride > 0f) (main - center(0)) / stride else 0f

    fun slotAt(main: Float): Int {
        var best = 0
        for (index in 1 until count) if (abs(center(index) - main) < abs(center(best) - main)) best = index
        return best
    }

    /** Whether [main] is on the last slot, or past the bar's end. */
    fun onLast(main: Float): Boolean = count > 0 && main >= center(count - 1) - stride / 2f
}

internal fun smoothstep(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** How far a pull of [overshoot] goes against a rubber band that never passes [limit]. */
internal fun rubberBand(overshoot: Float, limit: Float): Float {
    if (limit <= 0f) return 0f
    val pull = 1f - 1f / (abs(overshoot) * 0.55f / limit + 1f)
    return limit * pull * sign(overshoot)
}

/** The lens at [position] in slots, past either end of [last] held back by a rubber band. */
internal fun overdragged(position: Float, last: Int): Float = when {
    position < 0f -> rubberBand(position, GlassBar.OVERDRAG)
    position > last -> last + rubberBand(position - last, GlassBar.OVERDRAG)
    else -> position
}

/** Where a flick let go at [position] moving [velocity] slots a second lands: carried on, but at most one tab past [under]. */
internal fun flungTo(position: Float, velocity: Float, under: Int, last: Int): Int =
    round(position + velocity * GlassBar.FLING_PROJECTION).toInt().coerceIn(under - 1, under + 1).coerceIn(0, last)

private fun saturate(value: Float): Float = 1f - 2f / (exp(2f * value) + 1f)

/** The lens's stretch for its [velocity] and [acceleration], in slots: drawn out as it speeds, squashed as it brakes. */
internal fun jellyTarget(velocity: Float, acceleration: Float): Float {
    val braking = max(0f, -acceleration * sign(velocity))
    return GlassBar.JELLY_STRETCH * saturate(abs(velocity) / GlassBar.JELLY_SPEED) - GlassBar.JELLY_SQUASH * saturate(braking / GlassBar.JELLY_BRAKE)
}

/** The menu's two contents crossing as the glass grows: the icons leave over its first 60 %, the rows arrive from 20 %. */
internal fun tabsOpacity(progress: Float): Float = 1f - smoothstep(0f, 0.6f, progress)
internal fun rowsOpacity(progress: Float): Float = smoothstep(0.2f, 0.9f, progress)
