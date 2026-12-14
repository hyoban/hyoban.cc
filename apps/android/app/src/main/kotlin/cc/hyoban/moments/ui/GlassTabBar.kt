package cc.hyoban.moments.ui

import android.graphics.BlurMaskFilter
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.LocalReducedMotion
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Haptics
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.rememberHaptics
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.theme.LocalDarkTheme
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.ui.theme.GlassShadows
import cc.hyoban.moments.ui.theme.Blur
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import androidx.compose.animation.core.snap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import cc.hyoban.moments.ui.components.rememberPredictiveBack
import cc.hyoban.moments.ui.design.LocalContentColor

// The tab bar as a pane of glass, after the iOS tab bar as Comma and FlClash (prism_ui) measured
// it: the page blurred under a capsule, the chosen tab on a platter, and a press swelling the bar
// and lifting the platter into a clear lens that bends the bar under its rim and shows the icons
// under it magnified in ink. Dragged, the lens follows the finger, stretching as it speeds
// and squashing as it brakes, and past either end the bar pulls after it; let go, it is carried
// on by the flick at most one tab further, rises all the way if it has not, flies there and lands.
// Its last slot stands for a menu of further pages, showing the one last chosen with a chevron;
// pressed, or reached by the lens and held, the glass grows out of the bar into the menu, the
// lens turning into its indicator, the icons blurring out as its rows blur in.

/** A place on the bar, or a row of its menu. [dot], when given, is what the dot on it says to a screen reader. */
internal data class BarSlot(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val dot: String? = null,
)

/**
 * [value], or the one given before while it is equal: a list built afresh each time the app is
 * composed then lets what takes it skip.
 */
@Composable
internal fun <T> rememberStable(value: T): T {
    val held = remember { arrayOfNulls<Any?>(1).also { it[0] = value } }
    if (held[0] != value) held[0] = value
    @Suppress("UNCHECKED_CAST")
    return held[0] as T
}

/** A colour matrix that saturates by [saturation] and scales brightness by [brightness]. */
private fun glassMatrix(saturation: Float, brightness: Float): ColorFilter {
    val matrix = ColorMatrix().apply { setToSaturation(saturation) }
    if (brightness != 1f) {
        matrix.timesAssign(ColorMatrix(floatArrayOf(brightness, 0f, 0f, 0f, 0f, 0f, brightness, 0f, 0f, 0f, 0f, 0f, brightness, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    }
    return ColorFilter.colorMatrix(matrix)
}

/**
 * The bar's glass, after prism_ui's pill as iOS 27 draws its tab bar: the page blurred and
 * saturated under a thin tint, light or, in dark mode, the surface's.
 */
@Composable
private fun barGlassStyle(): HazeBlurStyle {
    val dark = LocalDarkTheme.current
    val tint = tokens.glass
    val page = tokens.bg
    return remember(tint, page, dark) {
        HazeBlurStyle {
            blurRadius(Blur.glass)
            noiseFactor(0f)
            backgroundColor(page)
            colorEffects(listOf(HazeColorEffect.colorFilter(glassMatrix(if (dark) 1.925f else 2.1f, 1f)), HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = 0.94f)))
        }
    }
}

/** The menu's glass, thicker than the bar's so its rows read over anything, as prism_ui's menu. */
@Composable
private fun menuGlassStyle(): HazeBlurStyle {
    val dark = LocalDarkTheme.current
    val tint = tokens.glassMenu
    val page = tokens.bg
    return remember(tint, page, dark) {
        HazeBlurStyle {
            blurRadius(Blur.glassMenu)
            noiseFactor(0f)
            backgroundColor(page)
            colorEffects(listOf(HazeColorEffect.colorFilter(glassMatrix(if (dark) 1.75f else 2f, if (dark) 1.8f else 1.1f)), HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = 0.94f)))
        }
    }
}

/** The bar's rim: light just inside its top and bottom alike, none down its ends. */
@Composable
private fun rimBrush(): Brush {
    val light = tokens.glassRim
    return Brush.verticalGradient(0f to light, 0.3f to Color.Transparent, 0.7f to Color.Transparent, 1f to light)
}

/**
 * The platter the chosen tab rests on: a light one in light mode, and in dark mode one darker
 * than the bar, sunk into it, as the iOS tab bar marks its selection.
 */
@Composable
private fun platterColor(): Color = tokens.glassPlatter

/** The bar's transform under a press and a pull, about its middle. */
private fun GraphicsLayerScope.barTransform(state: GlassTabBarState, g: BarGeometry) {
    val (along, across) = state.barScale(g)
    if (g.vertical) {
        scaleX = across
        scaleY = along
        translationY = state.pull.value
    } else {
        scaleX = along
        scaleY = across
        translationX = state.pull.value
    }
}

/**
 * The bar: [slots] along it, the last the menu's when [menu] has rows, [selected] the slot on
 * the selection. [onSelect] takes a tab chosen, [onReselect] the chosen one tapped again. It
 * takes [GlassBar.HIT_SLOP] more on every side than it shows, for touches that just miss it.
 */
@Composable
internal fun GlassTabBar(
    state: GlassTabBarState,
    slots: List<BarSlot>,
    selected: Int,
    menu: List<BarSlot>,
    vertical: Boolean,
    haze: HazeState,
    onSelect: (Int) -> Unit,
    onReselect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The most the bar may take along its length; it overlaps its slots more to fit. */
    maxLength: Dp = Dp.Infinity,
) {
    val density = LocalDensity.current
    val slop = GlassBar.HIT_SLOP.dp
    val maxPx = if (maxLength == Dp.Infinity) Float.MAX_VALUE else with(density) { (maxLength - slop * 2).toPx() }
    val geometry = remember(slots.size, vertical, density, maxPx) { BarGeometry(slots.size, vertical, density.density, maxPx) }
    val haptics = rememberHaptics()
    val hasMenu = menu.isNotEmpty()
    state.geometry = geometry
    state.rows = menu.size
    LaunchedEffect(selected, geometry) { state.rest(selected) }
    val currentSelected by rememberUpdatedState(selected)
    val currentHasMenu by rememberUpdatedState(hasMenu)
    val select by rememberUpdatedState(onSelect)
    val reselect by rememberUpdatedState(onReselect)

    val lengthDp = with(density) { geometry.length.toDp() }
    val thickDp = GlassBar.THICKNESS.dp
    val barWidth = if (vertical) thickDp else lengthDp
    val barHeight = if (vertical) lengthDp else thickDp
    val capsule = RoundedCornerShape(50)
    val style = barGlassStyle()
    val rim = rimBrush()
    val platter = platterColor()
    val dark = LocalDarkTheme.current
    val accent = tokens.accent
    // Under the lens the icons are magnified in ink, as Here marks a choice, not tinted as iOS does.
    val ink = tokens.tx
    val page = tokens.bg
    val menuLabel = stringResource(Res.string.tab_menu_open)
    val lensOptics = remember(dark) { LensOptics.lens(dark) }
    val contentOptics = remember(dark) { LensOptics.content(dark) }
    val room = GlassBar.EFFECT_ROOM.dp
    val slopPx = with(density) { slop.toPx() }

    Box(
        modifier
            .size(barWidth + slop * 2, barHeight + slop * 2)
            // Grown into the menu, the bar is the menu's glass, which the menu's layer draws.
            .graphicsLayer { alpha = if (state.open.value > 0.001f || state.menuOpen) 0f else 1f }
            // One gesture handler for the bar's life: the bar's length may change under a finger.
            .pointerInput(state) {
                barGestures(state, { state.geometry ?: geometry }, slopPx, { currentHasMenu }, { currentSelected }, haptics, { select(it) }, { reselect(it) })
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(barWidth, barHeight)
                .onGloballyPositioned {
                    state.bar = it.boundsInRoot()
                    state.touchOrigin = state.bar.topLeft - Offset(slopPx, slopPx)
                }
                // One group of tabs, read out as which of how many.
                .semantics {
                    selectableGroup()
                    collectionInfo = if (vertical) CollectionInfo(slots.size, 1) else CollectionInfo(1, slots.size)
                },
        ) {
            // No shadow under the glass, as iOS's tab bar has none: in light mode, a faint dark line
            // round it, outside it, in a layer of its own that the bending glass can't cut off.
            val glassLine = tokens.glassLine
            if (glassLine.alpha > 0f) {
                Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) {
                    val line = 0.67.dp.toPx()
                    drawRoundRect(
                        glassLine, Offset(-line / 2f, -line / 2f), Size(size.width + line, size.height + line),
                        CornerRadius(min(size.width, size.height) / 2f + line / 2f), style = Stroke(line),
                    )
                }
            }
            // The glass, its platter and the press's light, bent under the lens's rim.
            EffectLayer(state, geometry, room, effect = { roomPx -> lensRenderEffect(state, geometry, lensOptics, page, roomPx) }) {
                // The blur in a node of its own: what moves on the glass is drawn over it, so the
                // page under the bar is blurred again only when the page changes.
                Box(
                    Modifier.fillMaxSize()
                        .clip(capsule)
                        .hazeBlur(HazeInput.Sources(haze), style)
                        .border(1.3.dp, rim, capsule),
                )
                Box(
                    Modifier.fillMaxSize()
                        .clip(capsule)
                        .drawBehind {
                            drawPlatter(state, geometry, platter)
                            drawGlow(state, geometry)
                        },
                )
            }
            // The lens's soft shadow round it, which nothing clips.
            Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) { drawLensShadow(state, geometry, dark) }
            if (refractionShaders == null) {
                // Without a shader for the glass, a pane stands for the lens.
                Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) { drawLensPane(state, geometry, dark, rim) }
            }
            // The icons: as they are outside the lens, and inside it in ink, magnified and bent.
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { barTransform(state, geometry) }
                    .drawWithContent {
                        val scope = this
                        drawOutsideLens(state, geometry) { scope.drawContent() }
                    },
            ) { Glyphs(geometry, slots, selected, hasMenu, tint = null) }
            val lifted by remember(state) { derivedStateOf { state.lift.value > 0.001f } }
            if (lifted) {
                EffectLayer(state, geometry, room, effect = { roomPx -> lensRenderEffect(state, geometry, contentOptics, null, roomPx) }) {
                    Box(
                        Modifier.fillMaxSize().drawWithContent {
                            val scope = this
                            drawInsideLens(state, geometry) { scope.drawContent() }
                        },
                    ) {
                        Glyphs(geometry, slots, selected, hasMenu, tint = ink)
                    }
                }
            }
            // The dots over everything: no glass bends or covers an owner's mark.
            Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) {
                slots.forEachIndexed { index, slot ->
                    if (slot.dot == null) return@forEachIndexed
                    val c = geometry.center(index)
                    val reach = GlassBar.DOT_REACH.dp.toPx() * 0.85f
                    val at = if (geometry.vertical) Offset(size.width / 2f + reach, c - reach) else Offset(c + reach, size.height / 2f - reach)
                    drawCircle(accent, GlassBar.DOT.dp.toPx() / 2f, at)
                }
            }
            // What a screen reader finds: each slot, the last opening the menu.
            slots.forEachIndexed { index, slot ->
                val isMenu = hasMenu && index == slots.lastIndex
                val c = with(density) { geometry.center(index).toDp() }
                val half = with(density) { (geometry.item / 2f).toDp() }
                Box(
                    Modifier
                        .offset(if (vertical) 0.dp else c - half, if (vertical) c - half else 0.dp)
                        .size(if (vertical) thickDp else half * 2, if (vertical) half * 2 else thickDp)
                        .testTag(if (isMenu) "tab_menu" else "tab_${slot.key}")
                        .semantics {
                            contentDescription = slot.label
                            slot.dot?.let { stateDescription = it }
                            collectionItemInfo = if (vertical) CollectionItemInfo(index, 1, 0, 1) else CollectionItemInfo(0, 1, index, 1)
                            role = Role.Tab
                            this.selected = index == selected
                            if (isMenu) {
                                // Its page, or the menu once that page is shown; the menu also as an action of its own.
                                onClick(if (index == currentSelected) menuLabel else null) {
                                    if (index == currentSelected) state.openMenu() else select(index)
                                    true
                                }
                                customActions = listOf(CustomAccessibilityAction(menuLabel) { state.openMenu(); true })
                            } else {
                                onClick { if (index == currentSelected) reselect(index) else select(index); true }
                            }
                        },
                )
            }
        }
    }
}

/**
 * A layer with the bar's transform and a render effect, with [room] around the bar to draw in:
 * a render effect draws nothing outside its layer, and the lens stands out of the bar.
 */
@Composable
private fun EffectLayer(
    state: GlassTabBarState,
    geometry: BarGeometry,
    room: Dp,
    effect: GraphicsLayerScope.(roomPx: Float) -> RenderEffect?,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val roomPx = with(density) { room.toPx() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val extra = (roomPx * 2).toInt()
                    val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth + extra, constraints.maxHeight + extra))
                    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-extra / 2, -extra / 2) }
                }
                .graphicsLayer {
                    barTransform(state, geometry)
                    renderEffect = effect(roomPx)
                }
                .padding(room),
        ) { content() }
    }
}

/** The bar's icons, each centred on its slot, in [tint] or their own colours. */
@Composable
private fun Glyphs(geometry: BarGeometry, slots: List<BarSlot>, selected: Int, hasMenu: Boolean, tint: Color?) {
    slots.forEachIndexed { index, slot ->
        BarGlyph(geometry, index, slot, index == selected, chevron = hasMenu && index == slots.lastIndex, tint = tint)
    }
}

/** One icon on the bar, the last slot's with its chevron. */
@Composable
private fun BarGlyph(geometry: BarGeometry, index: Int, slot: BarSlot, chosen: Boolean, chevron: Boolean, tint: Color?) {
    val reduced = LocalReducedMotion.current
    val own by animateColorAsState(if (chosen) tokens.tx else tokens.tx3, if (reduced) snap() else AppTheme.motionScheme.fastEffectsSpec(), label = "tab")
    val color = tint ?: own
    val glyph = GlassBar.GLYPH.dp
    val extra = if (chevron) GlassBar.CHEVRON + GlassBar.CHEVRON_GAP else 0f
    val center = geometry.center(index)
    Box(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val x = if (geometry.vertical) (constraints.maxWidth - placeable.width) / 2 else (center - placeable.width / 2f).toInt()
                    val y = if (geometry.vertical) (center - placeable.height / 2f).toInt() else (constraints.maxHeight - placeable.height) / 2
                    placeable.place(x, y)
                }
            }
            .size(glyph + extra.dp, glyph),
    ) {
        Icon(if (chosen) slot.selectedIcon else slot.icon, contentDescription = null, Modifier.size(glyph).align(Alignment.CenterStart), tint = color)
        if (chevron) {
            // Up and down, muted beside the glyph: the slot opens a menu of pages.
            Box(
                Modifier.size(GlassBar.CHEVRON.dp, glyph).align(Alignment.CenterEnd).drawWithCache {
                    val scale = GlassBar.CHEVRON_SCALE
                    val reach = 4.6.dp.toPx() * scale
                    val leg = 4.2.dp.toPx() * scale
                    val gap = 2.6.dp.toPx() * scale
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val stroke = Stroke(1.9.dp.toPx() * scale, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val path = Path().apply {
                        moveTo(cx - reach, cy - gap); lineTo(cx, cy - gap - leg); lineTo(cx + reach, cy - gap)
                        moveTo(cx - reach, cy + gap); lineTo(cx, cy + gap + leg); lineTo(cx + reach, cy + gap)
                    }
                    onDrawBehind {
                        drawPath(path, color.copy(alpha = color.alpha * GlassBar.CHEVRON_ALPHA), style = stroke)
                    }
                },
            )
        }
    }
}

/** The lens's length along the bar now: from the platter's to the lifted lens's, drawn out by its stretch. */
private fun lensMain(state: GlassTabBarState, g: BarGeometry): Float =
    (g.restMain + g.lensGrowth * state.lift.value) * (1f + state.stretch)

private fun lensCross(state: GlassTabBarState, g: BarGeometry): Float =
    (g.restCross + g.lensGrowth * state.lift.value) * (1f - state.stretch * GlassBar.JELLY_ASPECT)

internal fun lensRect(state: GlassTabBarState, g: BarGeometry, width: Float, height: Float): Rect {
    val pulse = 1f + 0.06f * state.pulse.value
    val main = lensMain(state, g) * pulse
    val cross = lensCross(state, g) * pulse
    val c = state.center
    return if (g.vertical) Rect(width / 2f - cross / 2f, c - main / 2f, width / 2f + cross / 2f, c + main / 2f)
    else Rect(c - main / 2f, height / 2f - cross / 2f, c + main / 2f, height / 2f + cross / 2f)
}

/** The lens's outline, into one path kept for it: drawn every frame the lens is up. */
private val lensOutline = Path()

private fun lensPath(r: Rect): Path = lensOutline.apply {
    rewind()
    val radius = min(r.width, r.height) / 2f
    addRoundRect(RoundRect(r, CornerRadius(radius)))
}

/** The platter under the chosen tab, clearing as it lifts into the lens. */
private fun DrawScope.drawPlatter(state: GlassTabBarState, g: BarGeometry, platter: Color) {
    val shown = 1f - state.lift.value.coerceIn(0f, 1f)
    if (shown <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    drawRoundRect(platter.copy(alpha = platter.alpha * shown), r.topLeft, r.size, CornerRadius(min(r.width, r.height) / 2f))
}

/** The light a press sheds from the finger, washed over the bar and spreading as it fades. */
private fun DrawScope.drawGlow(state: GlassTabBarState, g: BarGeometry) {
    val glow = state.glow.value
    if (glow <= 0.001f) return
    val strength = GlassBar.GLOW_PEAK * glow * glow
    val reach = GlassBar.GLOW_REACH.dp.toPx() * (1f + GlassBar.GLOW_GROWTH * state.glowSpread.value)
    drawRect(Color.White.copy(alpha = strength * GlassBar.GLOW_WASH))
    // A Gaussian's fall as a radial gradient reaching twice its spread.
    val centre = Color.White.copy(alpha = strength * (1f - GlassBar.GLOW_WASH))
    drawCircle(
        Brush.radialGradient(
            0f to centre, 0.35f to centre.copy(alpha = centre.alpha * 0.6f), 0.7f to centre.copy(alpha = centre.alpha * 0.14f), 1f to Color.Transparent,
            center = state.glowAt, radius = reach * 2f,
        ),
        radius = reach * 2f,
        center = state.glowAt,
    )
}

/** Reusable native paint + cached blur radius for lens/menu soft drop shadows (drawn on Main thread). */
private val shadowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
private var shadowBlurPx = -1f
private val layerPaint = Paint()

private fun configuredShadowPaint(alpha: Float, blurPx: Float): android.graphics.Paint {
    shadowPaint.color = Color.Black.copy(alpha = alpha).toArgb()
    if (shadowBlurPx != blurPx) {
        shadowPaint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        shadowBlurPx = blurPx
    }
    return shadowPaint
}

/** The lens's soft drop, outside it only. */
private fun DrawScope.drawLensShadow(state: GlassTabBarState, g: BarGeometry, dark: Boolean) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    val radius = min(r.width, r.height) / 2f
    val shadow = GlassShadows.lens
    val alpha = (if (dark) shadow.dark else shadow.light) * up
    clipPath(lensPath(r), ClipOp.Difference) {
        drawIntoCanvas { canvas ->
            val paint = configuredShadowPaint(alpha, shadow.blur.toPx())
            val dy = shadow.y.toPx()
            canvas.nativeCanvas.drawRoundRect(r.left, r.top + dy, r.right, r.bottom + dy, radius, radius, paint)
        }
    }
}

/** Where the glass can't be drawn: a light pane with a rim for the lens. */
private fun DrawScope.drawLensPane(state: GlassTabBarState, g: BarGeometry, dark: Boolean, rim: Brush) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    val radius = CornerRadius(min(r.width, r.height) / 2f)
    drawRoundRect(Color.White.copy(alpha = (if (dark) 0.1f else 0.55f) * up), r.topLeft, r.size, radius)
    drawRoundRect(rim, r.topLeft, r.size, radius, alpha = up, style = Stroke(1.2.dp.toPx()))
}

/** Draws [content] outside the lens, and inside it fading out as the lens lifts. */
private fun DrawScope.drawOutsideLens(state: GlassTabBarState, g: BarGeometry, content: DrawScope.() -> Unit) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) {
        content()
        return
    }
    val path = lensPath(lensRect(state, g, size.width, size.height))
    clipPath(path, ClipOp.Difference) { content() }
    // Fading needs a layer of its own; once the lens is up there is nothing left to fade.
    if (up < 0.999f) {
        drawIntoCanvas { canvas ->
            val bounds = Rect(Offset.Zero, size)
            layerPaint.alpha = 1f - up
            canvas.saveLayer(bounds, layerPaint)
            clipPath(path) { content() }
            canvas.restore()
        }
    }
}

/** Draws [content] inside the lens, magnified about its middle as it lifts, coming in as it does. */
private fun DrawScope.drawInsideLens(state: GlassTabBarState, g: BarGeometry, content: DrawScope.() -> Unit) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    val inside: DrawScope.() -> Unit = {
        clipPath(lensPath(r)) {
            scale(1f + GlassBar.LENS_MAGNIFY * up, r.center) { content() }
        }
    }
    // Fading needs a layer of its own, but not once the lens is all the way up.
    if (up >= 0.999f) {
        inside()
        return
    }
    drawIntoCanvas { canvas ->
        layerPaint.alpha = up
        canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
        inside()
        canvas.restore()
    }
}

/**
 * A press on the bar, measured from [slop] outside it: a tap, a drag of the lens, or the menu
 * opened from the last slot.
 */
private suspend fun PointerInputScope.barGestures(
    state: GlassTabBarState,
    geometry: () -> BarGeometry,
    slop: Float,
    hasMenu: () -> Boolean,
    selected: () -> Int,
    haptics: Haptics,
    onSelect: (Int) -> Unit,
    onReselect: (Int) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    // A press while the menu is still folding ends the fold: the bar under the finger is the bar.
    if (!state.menuOpen && state.open.value > 0f) state.dismissMenu()
    fun local(p: Offset) = p - Offset(slop, slop)
    val vertical = geometry().vertical
    fun main(p: Offset) = if (vertical) p.y else p.x
    val menu = hasMenu()
    val last = geometry().count - 1
    val at0 = local(down.position)
    val start = geometry().slotAt(main(at0))
    state.press(at0)
    val chosen = selected()
    // The last slot already shown, a press on it opens the menu at once; otherwise it is a tab
    // like the others, and holding on it, or sliding up off it, opens the menu.
    if (menu && start == last && chosen == last) {
        down.consume()
        haptics.tick()
        state.openMenu()
        trackMenu(state, down.id, haptics)
        return@awaitEachGesture
    }
    if (start == chosen) {
        // A quick tap on the chosen tab only pulses it; a hold lifts the lens.
        val up = withTimeoutOrNull(GlassBar.RESELECT_TAP_MS) { waitForUpOrCancellation() }
        if (up != null) {
            up.consume()
            state.pulseSelection()
            onReselect(chosen)
            return@awaitEachGesture
        }
    }
    down.consume()
    val tracker = VelocityTracker()
    tracker.addPointerInputChange(down)
    var at = at0
    state.liftAt(start, main(at), onLens = start == chosen)
    var moved = false
    var dwellAt = main(at)
    var dwellSince = System.currentTimeMillis()
    var settled = false
    try {
        while (true) {
            val g = geometry()
            val onLast = menu && g.onLast(main(at))
            val event = if (onLast) {
                withTimeoutOrNull((GlassBar.MENU_DWELL_MS - (System.currentTimeMillis() - dwellSince)).coerceAtLeast(1L)) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }
            if (event == null) {
                // Held on the last slot: the lens becomes the menu's indicator.
                settled = true
                val lens = state.lensInWindow()
                state.dismiss(chosen)
                haptics.tick()
                state.openMenu(lens)
                trackMenu(state, down.id, haptics)
                return@awaitEachGesture
            }
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) break
            tracker.addPointerInputChange(change)
            if (!change.pressed) {
                change.consume()
                settled = true
                val target = if (moved) {
                    val v = tracker.calculateVelocity()
                    state.flungSlot(if (vertical) v.y else v.x)
                } else {
                    start
                }
                // Choosing ticks once, as the lens lands on its tab; the last slot's is the page it shows.
                state.drop(target, onLanding = if (target != chosen) haptics::tick else null)
                if (target != chosen) onSelect(target)
                return@awaitEachGesture
            }
            change.consume()
            at = local(change.position)
            // Slid up off the last slot: the lens becomes the menu's indicator, and the same finger picks a row.
            val across = if (vertical) at0.x - at.x else at0.y - at.y
            if (menu && g.onLast(main(at)) && across > GlassBar.MENU_REACH * density) {
                settled = true
                val lens = state.lensInWindow()
                state.dismiss(chosen)
                haptics.tick()
                state.openMenu(lens)
                trackMenu(state, down.id, haptics, reachedRows = true)
                return@awaitEachGesture
            }
            // Until the finger has moved past the touch slop, the lens stays on the tab pressed.
            if (!moved && abs(main(at) - main(at0)) < viewConfiguration.touchSlop) continue
            moved = true
            state.follow(at)
            if (abs(main(at) - dwellAt) > GlassBar.DWELL_SLOP * density) {
                dwellAt = main(at)
                dwellSince = System.currentTimeMillis()
            }
        }
    } finally {
        // Taken away from the finger, the lens lands back where it lifted.
        if (!settled) state.drop(chosen)
    }
}

/**
 * The finger that opened the menu, sliding up onto its rows: let go on one, it is picked.
 * [reachedRows]: the finger is already up off the bar, and picks rows as it moves.
 */
private suspend fun AwaitPointerEventScope.trackMenu(state: GlassTabBarState, id: PointerId, haptics: Haptics, reachedRows: Boolean = false) {
    val origin = state.touchOrigin
    var reached = reachedRows
    var from = Float.NaN
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == id } ?: return
        val p = origin + change.position
        if (from.isNaN()) from = p.y
        // Rows are picked only once the finger has moved up off the bar.
        if (!reached && from - p.y > GlassBar.MENU_REACH * density) reached = true
        val row = if (reached) state.rowAt(p) else -1
        if (!change.pressed) {
            change.consume()
            when {
                row >= 0 -> state.pick?.invoke(row)
                // Let go on the bar, the menu stays open to be tapped, its indicator on the page
                // shown; anywhere else, it closes.
                !state.bar.contains(p) && state.rowAt(p) < 0 -> state.closeMenu()
                else -> state.point(-1, lifted = true)
            }
            return
        }
        change.consume()
        // Until the finger moves up off the bar it picks nothing, and the indicator stays put; each
        // row it comes onto ticks.
        if (reached && row != state.highlighted) {
            if (row >= 0) haptics.tick()
            state.point(row)
        }
    }
}

/** Blurs this layer by [radius] px, and not at all under a pixel, where a blur costs and shows nothing. */
private fun GraphicsLayerScope.blurBy(radius: Float) {
    renderEffect = if (radius < 1f) null else BlurEffect(radius, radius, TileMode.Decal)
}

private fun lerp(a: Rect, b: Rect, t: Float): Rect = Rect(
    a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t,
    a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t,
)

/**
 * The menu, over the whole window: the bar's glass grown into a panel of [rows], [chosen] the one
 * on the selection. The bar's row of [slots] blurs out drawn in with the glass as the rows rise
 * in one after another, riding the glass's top edge. Anywhere outside it, or back, closes it.
 */
@Composable
internal fun GlassTabMenu(
    state: GlassTabBarState,
    slots: List<BarSlot>,
    selected: Int,
    rows: List<BarSlot>,
    chosen: Int,
    haze: HazeState,
    onPick: (Int) -> Unit,
) {
    val picked by rememberUpdatedState(onPick)
    val haptics = rememberHaptics()
    LaunchedEffect(state) {
        state.pick = { row ->
            haptics.tick()
            state.closeMenu(into = row)
            picked(row)
        }
    }
    // Back folds the menu under the finger as the system's back gesture is made, and closes it.
    state.back = rememberPredictiveBack(state.menuOpen) { state.closeMenu() }
    state.chosenRow = chosen
    state.ensureRows(rows.size)
    // Larger text, taller rows: the label's line grows with it, the padding round it doesn't.
    state.rowHeight = GlassBar.MENU_ROW + (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * GlassBar.MENU_ROW_TEXT
    // Composed only as the menu comes and goes, not on every frame of its growth.
    val shown by remember(state) { derivedStateOf { state.menuShown } }
    if (!shown) return
    val g = state.geometry ?: return
    val density = LocalDensity.current
    val dark = LocalDarkTheme.current
    val style = menuGlassStyle()
    val platter = platterColor()
    val menuLine = tokens.glassMenuLine
    val menuShine = tokens.glassMenuShine
    val lensBody = if (dark) tokens.surface.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.9f)
    val accent = tokens.accent
    val closeLabel = stringResource(Res.string.action_close)
    val menuName = stringResource(Res.string.tab_menu)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val corner = with(density) { GlassBar.MENU_CORNER.dp.toPx() }
    // The glass, from the bar's shape to the menu's, drawn in along the bar as it changes.
    val glass: () -> Pair<Rect, Float> = {
        val t = state.grown
        val from = state.bar
        val to = state.menuRect()
        var r = lerp(from, to, t)
        val pinch = state.pinch.value.coerceAtLeast(0f)
        r = if (g.vertical) {
            val h = r.height * (1f - pinch)
            Rect(r.left, r.bottom - h, r.right, r.bottom)
        } else {
            val w = r.width * (1f - pinch)
            Rect(r.center.x - w / 2f, r.top, r.center.x + w / 2f, r.bottom)
        }
        val radius = min(from.width, from.height) / 2f + (corner - min(from.width, from.height) / 2f) * t
        r.translate(-origin) to radius
    }
    // How far the glass's top still lies below the open menu's: the rows ride it.
    val rise: () -> Float = { glass().first.top + origin.y - state.menuRect().top }
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .then(if (state.menuOpen) Modifier.pointerInput(state) { detectTapGestures { state.closeMenu() } } else Modifier),
    ) {
        // One soft drop under the glass.
        Canvas(Modifier.fillMaxSize()) {
            val (r, radius) = glass()
            val shadow = GlassShadows.menu
            val strength = (if (dark) shadow.dark else shadow.light) * state.grown.coerceIn(0f, 1f)
            if (strength <= 0.001f) return@Canvas
            drawIntoCanvas { canvas ->
                val paint = configuredShadowPaint(strength, shadow.blur.toPx())
                val dy = shadow.y.toPx()
                canvas.nativeCanvas.drawRoundRect(r.left, r.top + dy, r.right, r.bottom + dy, radius, radius, paint)
            }
        }
        Box(
            Modifier
                .layout { measurable, _ ->
                    val (r, _) = glass()
                    val placeable = measurable.measure(Constraints.fixed(r.width.toInt().coerceAtLeast(1), r.height.toInt().coerceAtLeast(1)))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .offset { glass().first.topLeft.round() }
                .graphicsLayer {
                    shape = RoundedCornerShape(glass().second)
                    clip = true
                }
                .hazeBlur(HazeInput.Sources(haze), style)
                .drawWithContent {
                    drawContent()
                    drawMenuRim(glass().second, menuLine, menuShine)
                }
                // Taps on the glass stay on it.
                .pointerInput(Unit) { detectTapGestures { } },
        )
        // The bar's row as it was, going: its selection, icons and dots, drawn in with the glass.
        val barSize = with(density) { DpSize(state.bar.width.toDp(), state.bar.height.toDp()) }
        Box(
            Modifier
                .offset { (state.bar.topLeft - origin).round() }
                .size(barSize)
                .graphicsLayer {
                    val t = state.grown.coerceIn(0f, 1f)
                    val showing = tabsOpacity(t)
                    alpha = showing
                    val drawnIn = 1f - state.pinch.value.coerceAtLeast(0f)
                    if (g.vertical) scaleY = drawnIn else scaleX = drawnIn
                    blurBy(GlassBar.MORPH_BLUR.dp.toPx() * (1f - showing))
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                // The selection belongs to the row; one the indicator is flying back into is drawn by it.
                if (state.closingInto != null || selected !in slots.indices) return@Canvas
                val r = state.restInWindow(selected).translate(-state.bar.topLeft)
                drawRoundRect(platter, r.topLeft, r.size, CornerRadius(min(r.width, r.height) / 2f))
            }
            Glyphs(g, slots, selected, hasMenu = rows.isNotEmpty(), tint = null)
            Canvas(Modifier.fillMaxSize()) {
                slots.forEachIndexed { index, slot ->
                    if (slot.dot == null) return@forEachIndexed
                    val c = g.center(index)
                    val reach = GlassBar.DOT_REACH.dp.toPx() * 0.85f
                    val at = if (g.vertical) Offset(size.width / 2f + reach, c - reach) else Offset(c + reach, size.height / 2f - reach)
                    drawCircle(accent, GlassBar.DOT.dp.toPx() / 2f, at)
                }
            }
        }
        // The indicator under the rows: the lens it began as, turning grey as the glass grows; easing
        // from row to row under the finger; after a pick, flying back into the bar's selection.
        Canvas(Modifier.fillMaxSize()) {
            val t = state.grown.coerceIn(0f, 1f)
            val row = state.rowInWindow(state.indicatorRow).translate(0f, rise())
            val from = state.carriedFrom
            val into = state.closingInto
            var shownNow = state.indicatorShow
            var color = platter
            val r = when {
                !state.menuOpen && into != null -> {
                    val leg = 1f - t
                    shownNow = max(shownNow, smoothstep(0f, 0.45f, leg))
                    lerp(row, into, leg)
                }
                state.menuOpen && from != null -> {
                    color = lerp(lensBody, platter, smoothstep(0f, LENS_TO_GREY, t))
                    lerp(from, row, t)
                }
                else -> {
                    // Folding without a pick, it fades on its row.
                    if (!state.menuOpen) shownNow *= min(1f, t * 1.5f)
                    row
                }
            }.translate(-origin)
            if (shownNow <= 0.001f) return@Canvas
            drawRoundRect(color.copy(alpha = color.alpha * shownNow), r.topLeft, r.size, CornerRadius(min(r.width, r.height) / 2f))
        }
        // The rows, rising in one after another.
        val rowHeight = state.rowHeight.dp
        val pad = GlassBar.MENU_PADDING.dp
        Box(
            Modifier
                .layout { measurable, _ ->
                    val m = state.menuRect()
                    val placeable = measurable.measure(Constraints.fixed(m.width.toInt(), m.height.toInt()))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .offset { state.menuRect().translate(-origin).topLeft.round() }
                // A pane of its own as it opens, read out by its name, its rows a group of tabs.
                .semantics {
                    paneTitle = menuName
                    selectableGroup()
                    collectionInfo = CollectionInfo(rows.size, 1)
                    customActions = listOf(CustomAccessibilityAction(closeLabel) { state.closeMenu(); true })
                },
        ) {
            rows.forEachIndexed { index, row ->
                val on = index == chosen
                Box(
                    Modifier
                        .offset(pad, pad + rowHeight * index)
                        .layout { measurable, constraints ->
                            val w = constraints.maxWidth - (pad * 2).roundToPx()
                            val placeable = measurable.measure(Constraints.fixed(w.coerceAtLeast(0), rowHeight.roundToPx()))
                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                        }
                        .graphicsLayer {
                            val drop = state.rowDrops.getOrNull(index)?.value ?: 0f
                            val showing = state.rowShows.getOrNull(index)?.value ?: 1f
                            // Closing, or folded by a back gesture, the rows leave together as the glass folds.
                            val leaving = rowsOpacity(state.grown.coerceIn(0f, 1f))
                            translationY = drop * ROW_RISE.dp.toPx() + rise()
                            alpha = showing * leaving
                            blurBy(GlassBar.MORPH_BLUR.dp.toPx() * (1f - min(showing, leaving)))
                        }
                        .testTag("tab_menu_${row.key}")
                        .semantics {
                            role = Role.Tab
                            this.selected = on
                            collectionItemInfo = CollectionItemInfo(index, 1, 0, 1)
                            contentDescription = row.label
                            row.dot?.let { stateDescription = it }
                            onClick { state.pick?.invoke(index); true }
                        }
                        .pointerInput(row.key) { detectTapGestures { state.pick?.invoke(index) } },
                ) {
                    CompositionLocalProvider(LocalContentColor provides if (on) tokens.tx else tokens.tx2) {
                        Box(Modifier.offset(GlassBar.ROW_ICON_X.dp).align(Alignment.CenterStart).size(GlassBar.GLYPH.dp)) {
                            Icon(if (on) row.selectedIcon else row.icon, contentDescription = null, Modifier.fillMaxSize())
                            if (row.dot != null) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawCircle(accent, GlassBar.DOT.dp.toPx() / 2f, Offset(size.width, 0f))
                                }
                            }
                        }
                        Text(
                            row.label,
                            Modifier.offset(GlassBar.ROW_LABEL_X.dp).align(Alignment.CenterStart),
                            style = if (on) AppTheme.typography.body.strong else AppTheme.typography.body,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** The menu's edge: a faint dark line just inside it, and a band of light along its top. */
private fun DrawScope.drawMenuRim(radius: Float, edge: Color, shineColor: Color) {
    val line = 0.67.dp.toPx()
    drawRoundRect(
        edge, Offset(line / 2f, line / 2f), Size(size.width - line, size.height - line),
        CornerRadius(radius - line / 2f), style = Stroke(line),
    )
    val shine = Brush.verticalGradient(
        0f to shineColor, 0.3f to Color.Transparent, 1f to Color.Transparent,
    )
    drawRoundRect(shine, Offset(line, line), Size(size.width - line * 2, size.height - line * 2), CornerRadius(radius - line), style = Stroke(1.dp.toPx()))
}

private fun Offset.round(): IntOffset = IntOffset(x.toInt(), y.toInt())
