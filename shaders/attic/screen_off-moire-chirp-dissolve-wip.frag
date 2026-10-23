#extension GL_OES_EGL_image_external : require
#extension GL_OES_standard_derivatives : enable

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

// ---- Reuses the user's own "clumped chirp" backdrop math (AuraOrbit live
// wallpaper, renderLockScreen, CLUMP_MODE 3 "detuned beat") as the dissolve
// driver -- not a lookalike, the same equations -- instead of any of
// tonight's from-scratch fields. Purely analytic: position + progress only,
// zero content-coupling, so none of the fractal-dissolve line's aliasing
// problems apply here. `progress` (1-opacity, 0->1 over the 1200ms fade)
// stands in for the wallpaper's continuous `time` uniform, since ColorFade
// never exposes time/audio to this hook -- and audio/battery terms are
// dropped for the same reason (not available here).

const float BASE_FREQ  = 140.0; // original chirp constant from the wallpaper
const float DETUNE     = 8.0;   // dense-band count across the chirp
const float BEAT_GAMMA = 2.8;   // >1 widens the sparse nodes between bands

float signedPow(float x, float g){
    return sign(x) * pow(abs(x), g);
}

// carrier x slow envelope -- where env -> 0, strength parks at 0.5 and the
// fringes open right up. Verbatim from the wallpaper's mode-3 branch.
float chirpStrength(float e){
    float carrier = sin(e * (BASE_FREQ - DETUNE * 0.5));
    float env     = signedPow(cos(e * DETUNE * 0.5), BEAT_GAMMA);
    return 0.5 + 0.5 * carrier * env;
}

vec3 stateTint(float progress){
    // battery/powerConnected aren't available in this hook -- settle on the
    // wallpaper's healthy-battery teal, warming toward magenta as the fade
    // advances instead of reacting to real battery state
    vec3 teal    = vec3(0.0, 1.00, 0.65);
    vec3 magenta = vec3(1.0, 0.00, 0.45);
    return mix(teal, magenta, progress * 0.5);
}

void main(){
    vec2 texel = fwidth(UV);
    float aspect = texel.x / max(texel.y, 1e-9);

    float progress = clamp(1.0 - opacity, 0.0, 1.0);

    // matches the wallpaper's (-resolution + 2*fragCoord)/resolution.y
    vec2 uv = (UV - 0.5) * vec2(2.0 / aspect, 2.0);

    vec2 sensorCenter = vec2(0.0, -0.46);
    vec2 p1 = sensorCenter;
    vec2 p2 = sensorCenter + vec2(0.0, 0.95);

    float d1 = distance(uv, p1) * 0.75;
    float d2 = distance(uv, p2) * 0.75;

    float exp1 = d1 * d1 * d1;
    float exp2 = d2 * d2 * d2;

    float s1 = chirpStrength(exp1);
    float s2 = chirpStrength(exp2);

    // progress stands in for the wallpaper's wall-clock time here
    float t1 = progress * 30.0;
    float t2 = progress * 22.0;

    float h1 = (sin(t1 * s1) + 1.0) * 0.5;
    float h2 = (sin(t2 * s2) + 1.0) * 0.5;
    float height = h1 * h2; // same interference product that makes the hyperbolic filaments

    // ---- warp the REAL image instead of replacing it -- the same fix this
    // module already learned once (pixel-julia-burst.glsl): a UV
    // displacement on the actual scene keeps it recognizable and warping
    // through the pattern, where swapping to a synthetic colour reads as
    // unrelated noise covering the UI instead of the UI actually distorting.
    // `height`'s own spatial gradient is a pure analytic quantity (no
    // content coupling) so this carries none of tonight's aliasing risk.
    vec2  grad    = vec2(dFdx(height), dFdy(height));
    float gradLen = length(grad);
    vec2  gradDir = gradLen > 1e-5 ? grad / gradLen : vec2(0.0);
    float warpAmt = progress * progress * 0.09; // capped magnitude, not scaled by the raw (huge) gradient
    vec2  melt    = gradDir * warpAmt;
    vec3  warped  = texture2D(texUnit, clamp(UV + melt, 0.0, 1.0)).rgb;

    vec3 tint = stateTint(progress);
    vec3 col  = warped * mix(vec3(1.0), tint, progress * 0.6);
    col += tint * height * progress * 0.5;

    float snap = 1.0 - smoothstep(0.93, 1.0, progress);
    col *= snap;

    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(max(gamma, 0.05))), 1.0);
}
