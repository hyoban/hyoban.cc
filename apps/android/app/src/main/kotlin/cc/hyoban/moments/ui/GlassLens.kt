package cc.hyoban.moments.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.RenderEffect
import android.util.Log

/** The glass's optics, after prism_ui's lens styles measured on iOS 27, lengths in dp. */
internal class LensOptics(
    val refraction: Float,
    val bevel: Float,
    val dispersion: Float,
    val rim: Float,
    val rimWidth: Float,
    val hairline: Float,
    val endShade: Float,
    val brightness: Float,
) {
    companion object {
        /** The lens over the bar: raised, bending outward round its rim, lit and outlined. */
        fun lens(dark: Boolean) = LensOptics(
            refraction = -4.3f, bevel = 5.5f, dispersion = 6.5f, rim = if (dark) 0.3f else 0.6f, rimWidth = 1.1f,
            hairline = 0.42f, endShade = 0.045f, brightness = if (dark) 1.33f else 1f,
        )

        /** What the lens shows of the icons under it: bent in at its rim, unlit. */
        fun content(dark: Boolean) = LensOptics(
            refraction = 14f, bevel = 11.2f, dispersion = 3.6f, rim = 0f, rimWidth = 1f,
            hairline = 0f, endShade = 0f, brightness = if (dark) 1.33f else 1f,
        )
    }
}

// The lens's glass, after prism_ui's liquid_glass.frag (a Liquid Glass pane fitted to iOS 27) for
// a rounded rectangle: a raised lens reads outward along its normal by nothing at the rim and its
// full depth a bevel in, easing off toward the middle, a flat one reads from inside along a bevel
// of circular profile; red and blue part along the rim; the top and bottom are lit just inside a
// dark line that takes the outermost pixel; the rounded ends darken a little. What it reads beyond
// what the layer holds is [backdrop], the page, unless that is clear.
private const val LENS_GLASS = """
uniform shader content;
uniform float4 lens;
uniform float dp;
uniform float strength;
uniform float refraction;
uniform float bevel;
uniform float dispersion;
uniform float rim;
uniform float rimWidth;
uniform float hairline;
uniform float endShade;
uniform float brightness;
uniform half4 backdrop;

half4 sampleAt(float2 p) {
    half4 c = content.eval(p);
    return c + backdrop * (1.0 - c.a);
}

half4 main(float2 p) {
    float2 c = (lens.xy + lens.zw) * 0.5;
    float2 h = (lens.zw - lens.xy) * 0.5;
    float r = min(h.x, h.y);
    float2 cp = p - c;
    float2 q = abs(cp) - h + r;
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    // Half a pixel past the rim the pane still covers part of the pixel: its edge is smooth.
    if (d > 0.5 || strength <= 0.0) return content.eval(p);
    float inset = max(-d, 0.0);
    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    n *= float2(cp.x < 0.0 ? -1.0 : 1.0, cp.y < 0.0 ? -1.0 : 1.0);
    float bev = max(min(bevel * dp, r * 0.5), 0.001);
    float2 shift;
    if (refraction < 0.0) {
        shift = n * (-refraction * dp) * smoothstep(0.0, bev, inset) * (1.0 - smoothstep(bev, r, inset));
    } else {
        float rise = 1.0 - clamp(inset / bev, 0.0, 1.0);
        float depth = min(refraction * dp, r) * (1.0 - sqrt(1.0 - rise * rise));
        shift = -n * depth;
    }
    shift *= strength;
    half4 base = sampleAt(p + shift);
    float partReach = 10.0 * dp;
    float partHold = 7.0 * dp;
    if (dispersion > 0.0 && inset < partReach) {
        float2 part = n.yx * 0.5 * dispersion * dp
            * (0.6 + 0.4 * abs(n.y) * max(1.0 - inset / partHold, 0.0))
            * (1.0 - smoothstep(partHold, partReach, inset)) * strength;
        half4 red = sampleAt(p + shift + part);
        half4 blue = sampleAt(p + shift - part);
        base = half4(red.r, base.g, blue.b, max(base.a, max(red.a, blue.a)));
    }
    half a = base.a;
    half3 color = base.rgb * mix(1.0, brightness, strength);
    color *= 1.0 - endShade * strength * abs(n.x) * exp(-inset / (3.0 * dp));
    float line = 0.67 * dp;
    float facing = smoothstep(0.65, 0.95, abs(n.y));
    float band = clamp(1.0 - max(inset - line, 0.0) / (rimWidth * dp), 0.0, 1.0);
    float shine = min(rim * facing * band, 1.0) * strength;
    color += (half3(a) - color) * shine;
    // The dark line takes the outermost pixel: what lies under it, unbent, darkened.
    float lineCover = clamp(line - inset + 0.5, 0.0, 1.0) * strength;
    if (hairline > 0.0 && lineCover > 0.0) {
        half4 under = sampleAt(p);
        half3 darker = max(under.rgb - 0.298 * under.a, 0.22 * under.rgb);
        color = mix(color, mix(under.rgb, darker, hairline), lineCover);
        a = mix(a, under.a, lineCover);
    }
    half4 glass = half4(min(color, half3(a)), a);
    return mix(content.eval(p), glass, clamp(0.5 - d, 0.0, 1.0));
}
"""

/** One shader each for the lens over the bar and for what it shows of the icons: their uniforms differ. Android 13 on. */
internal val refractionShaders: Pair<RuntimeShader, RuntimeShader>? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        null
    } else {
        // A shader the device can't compile leaves the lens to the pane drawn without one.
        runCatching { RuntimeShader(LENS_GLASS) to RuntimeShader(LENS_GLASS) }
            .onFailure { Log.w("Moments", "The tab bar's glass shader didn't compile", it) }
            .getOrNull()
    }
}

/** The lens's glass over this layer, which holds the bar [room] in from its edges; [backdrop] what lies beyond the bar, or null to leave it clear. */
internal fun GraphicsLayerScope.lensRenderEffect(state: GlassTabBarState, g: BarGeometry, optics: LensOptics, backdrop: Color?, room: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val up = state.lift.value
    if (up <= 0.001f) return null
    val shaders = refractionShaders ?: return null
    val shader = if (backdrop != null) shaders.first else shaders.second
    val barWidth = size.width - room * 2
    val barHeight = size.height - room * 2
    val r = lensRect(state, g, barWidth, barHeight).translate(room, room)
    shader.setFloatUniform("lens", r.left, r.top, r.right, r.bottom)
    shader.setFloatUniform("dp", density)
    shader.setFloatUniform("strength", up.coerceIn(0f, 1f))
    shader.setFloatUniform("refraction", optics.refraction)
    shader.setFloatUniform("bevel", optics.bevel)
    shader.setFloatUniform("dispersion", optics.dispersion)
    shader.setFloatUniform("rim", optics.rim)
    shader.setFloatUniform("rimWidth", optics.rimWidth)
    shader.setFloatUniform("hairline", optics.hairline)
    shader.setFloatUniform("endShade", optics.endShade)
    shader.setFloatUniform("brightness", optics.brightness)
    val b = backdrop ?: Color.Transparent
    shader.setFloatUniform("backdrop", b.red * b.alpha, b.green * b.alpha, b.blue * b.alpha, b.alpha)
    return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}
