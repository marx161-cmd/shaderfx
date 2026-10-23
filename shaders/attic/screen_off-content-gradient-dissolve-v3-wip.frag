#extension GL_OES_EGL_image_external : require
#extension GL_OES_standard_derivatives : enable

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

// =====================================================================
//  v3 (2026-10-23): same look as v2, but progress is now real elapsed time
//  (see main()) and the framework gamma only acts in the blackout.
//
//  Screen-off dissolve -- torn / glitched / smeared, all of it derived
//  from the screenshot. No synthetic pattern is drawn anywhere.
//
//  TWO THINGS THE PREVIOUS VERSION GOT WRONG:
//
//  1. KEY DISTRIBUTION. It weighted the reveal key 0.95 toward edge
//     strength. On a UI screenshot, edge strength is a spike at zero with
//     a thin tail -- so the instant the threshold cleared that spike,
//     ~90% of the screen died within a few frames, leaving thin lines on
//     black for the remaining second. A reveal key has to be roughly
//     SPREAD over 0..1 or the dissolve is a step function. Now:
//     pow(edge, 0.45) to lift the crushed low end, plus a genuinely
//     high-frequency grain term at real weight. Frequency matters -- a
//     low-frequency smooth field driving reveal timing is a travelling
//     wave by construction. At ~13 cycles across the screen it reads as
//     grain instead.
//
//  2. DISSOLVED != BLACK. `col *= alive` discarded most of the frame in
//     the first 200ms. Dissolved area now becomes TORN MATERIAL: the
//     screenshot block-displaced, per-channel split and dripping. It
//     persists and keeps moving through the whole animation, thinning
//     gradually, and only the final 10% blacks it out.
//
//  MOVEMENT WITHOUT A CLOCK. There is no time uniform, so everything is
//  keyed to progress. The glitch reseeds on floor(p * GLITCH_STEPS) --
//  discrete, ~46ms apart. Stepped rather than smooth is what makes
//  tearing read as digital rather than as a slide.
//
//  Phases (p = 1 - opacity, 1200ms):
//    0.00-0.12  near-untouched. At p=0 the output is the screenshot exactly.
//    0.12-0.55  tearing starts in flat areas, channels begin separating
//    0.40-0.90  broad sweep; torn material fills the frame and drips
//    0.90-1.00  blackout, and only here
// =====================================================================

// ---------------- timeline ----------------
#define DISSOLVE_END   0.90
#define BLACK_START    0.90
#define GLITCH_STEPS  26.0   // discrete glitch reseeds across the animation

// ---------------- structure detection ----------------
#define GRAD_RAD_MIN   1.5
#define GRAD_RAD_MAX   5.0
#define EDGE_GAIN      7.0
#define EDGE_CURVE     0.45  // <1 spreads the crushed low end. Key knob.
#define GRAIN_FREQ    13.0   // high on purpose -- low frequency = wave bug
#define GRAIN_W        0.30

// ---------------- tearing / smear ----------------
#define TEAR_PX      150.0   // horizontal block displacement, max
#define GLITCH_BANDS  34.0   // horizontal band count
#define GLITCH_DENS    0.75  // fraction of bands torn at full progress
#define DRIP_PX       90.0   // vertical drip of dead material
#define DRIP_DIR      -1.0   // flip to +1.0 if the drip runs upward
#define STREAK_PX     70.0   // live-layer trail length
#define CHROMA_PX     14.0   // per-channel separation in dead material
#define DEAD_FLOOR     0.40  // how much dead material survives to the end
#define EXPOSURE       1.9   // mid-dissolve brightness lift

float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
vec3  fetch(vec2 uv){ return texture2D(texUnit, clamp(uv, 0.0, 1.0)).rgb; }
float lumAt(vec2 uv){ return luma(fetch(uv)); }

float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float vnoise(vec2 p){
    vec2 i = floor(p), f = fract(p);
    vec2 u = f*f*(3.0 - 2.0*f);
    return mix(mix(hash(i),                 hash(i + vec2(1.0, 0.0)), u.x),
               mix(hash(i + vec2(0.0,1.0)), hash(i + vec2(1.0,1.0)), u.x), u.y);
}

float fbm3(vec2 p){
    float v = 0.0, a = 0.5;
    for (int i = 0; i < 3; i++){ v += a*vnoise(p); p = p*2.07 + 11.3; a *= 0.52; }
    return v * 1.117;
}

// saturation only, never hue rotation -- pushing a pixel's own hue keeps it
// recognisably part of the UI; rotating it makes the colour ours.
vec3 satPush(vec3 c, float s){ return mix(vec3(luma(c)), c, s); }

vec2 contentGradient(vec2 uv, vec2 rad){
    float tl = lumAt(uv + vec2(-rad.x,  rad.y));
    float tc = lumAt(uv + vec2( 0.0,    rad.y));
    float tr = lumAt(uv + vec2( rad.x,  rad.y));
    float ml = lumAt(uv + vec2(-rad.x,  0.0));
    float mr = lumAt(uv + vec2( rad.x,  0.0));
    float bl = lumAt(uv + vec2(-rad.x, -rad.y));
    float bc = lumAt(uv + vec2( 0.0,   -rad.y));
    float br = lumAt(uv + vec2( rad.x, -rad.y));

    float gx = (tr + 2.0*mr + br) - (tl + 2.0*ml + bl);
    float gy = (tl + 2.0*tc + tr) - (bl + 2.0*bc + br);
    return vec2(gx, gy) * 0.25;
}

// Live layer: 7-tap smear along the edge tangent, mild chromatic bias.
vec3 streak(vec2 uv, vec2 dir, float lenPx, vec2 texel){
    vec3 acc  = vec3(0.0);
    vec3 wsum = vec3(0.0);
    for (int i = 0; i < 7; i++){
        float f = (float(i) / 6.0) * 2.0 - 1.0;
        vec3 s = fetch(uv + dir * (f * lenPx) * texel);
        vec3 w = vec3(max(0.0, 1.0 - abs(f - 0.35) * 1.5),
                      max(0.0, 1.0 - abs(f)        * 1.3),
                      max(0.0, 1.0 - abs(f + 0.35) * 1.5));
        acc  += s * w;
        wsum += w;
    }
    return acc / max(wsum, vec3(1e-4));
}

// Dead layer: 3 taps, each channel fetched at its OWN displacement, so the
// image genuinely separates into red/green/blue ghosts instead of merely
// being weighted toward them.
vec3 tornSample(vec2 uv, vec2 dir, float lenPx, float chromaPx, vec2 texel){
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 3; i++){
        float f = float(i) - 1.0;                    // -1, 0, 1
        vec2 o = dir * (f * lenPx) * texel;
        vec2 cs = dir * chromaPx * texel;
        acc.r += fetch(uv + o + cs).r;
        acc.g += fetch(uv + o).g;
        acc.b += fetch(uv + o - cs).b;
    }
    return acc / 3.0;
}

void main(){
    vec2 texel = fwidth(UV);
    // ---- real time, not the framework's shaped value ------------------
    // ColorFade feeds opacity = 1 - f^2 where f = AccelerateDecelerate(t)
    // = (1 - cos(pi t)) / 2  (ObjectAnimator default interpolator, verified
    // in DisplayPowerController / ColorFade.draw() 2026-10-23). Invert both
    // so p is the elapsed fraction of the 1200 ms. Without this the whole
    // dissolve sat in the last third of the animation.
    float f = sqrt(clamp(1.0 - opacity, 0.0, 1.0));
    float p = acos(clamp(1.0 - 2.0 * f, -1.0, 1.0)) / 3.14159265;

    float pa    = pow(clamp(p / DISSOLVE_END, 0.0, 1.0), 1.15);
    float black = smoothstep(BLACK_START, 1.0, p);

    // ---- structure ------------------------------------------------------
    vec2 gradRad = texel * mix(GRAD_RAD_MIN, GRAD_RAD_MAX, pa);
    vec2 g     = contentGradient(UV, gradRad);
    float gLen = length(g);
    vec2 gDir  = gLen > 1e-6 ? g / gLen : vec2(0.0, 1.0);
    vec2 tDir  = vec2(-gDir.y, gDir.x);
    float edgeRaw = clamp(gLen * EDGE_GAIN, 0.0, 1.0);
    float edge    = pow(edgeRaw, EDGE_CURVE);   // spread, do not leave linear

    // ---- glitch clock: discrete, so tearing pops rather than slides -----
    float gs = floor(p * GLITCH_STEPS);
    float band   = floor(UV.y * GLITCH_BANDS + hash(vec2(gs, 3.7)) * 9.0);
    float bh     = hash(vec2(band, gs));
    float active = step(1.0 - GLITCH_DENS * pa, hash(vec2(band * 1.7, gs * 0.31)));
    float tear   = (bh - 0.5) * 2.0 * active;

    // flat areas tear far, structured areas resist -- so text holds its
    // shape while backgrounds shred around it
    float resist = mix(1.0, 0.25, edge);
    vec2 tearOff = vec2(tear * TEAR_PX * pa * pa * resist, 0.0) * texel;

    float drip = DRIP_PX * pa * pa * resist
               * (0.35 + 0.65 * hash(vec2(floor(UV.x * 150.0), gs)));
    vec2 dripOff = vec2(0.0, drip * DRIP_DIR) * texel;

    // ---- the two layers -------------------------------------------------
    vec3 live = streak(UV, tDir, STREAK_PX * pa * mix(0.15, 1.0, edgeRaw), texel);

    vec3 dead = tornSample(UV + tearOff + dripOff, tDir,
                           STREAK_PX * 1.4 * pa,
                           CHROMA_PX * pa * (0.4 + 0.6 * abs(tear)),
                           texel);
    dead = satPush(dead, 1.0 + 1.1 * pa);
    dead *= mix(1.0, DEAD_FLOOR, smoothstep(0.35, 1.0, pa));

    // ---- WHEN each pixel goes -------------------------------------------
    // Edge still dominates, so text and borders survive longest, but the
    // grain term keeps the key spread so the dissolve sweeps continuously.
    float key = 0.52 * edge + 0.18 * luma(live);
    key = key * (1.0 - GRAIN_W) + fbm3(UV * GRAIN_FREQ) * GRAIN_W;
    key = clamp(key, 0.0, 1.0);

    float thr   = mix(-0.05, 1.10, pa);
    float bandw = clamp(fwidth(key) * 2.0 + 0.055, 0.03, 0.25);
    float alive = smoothstep(thr - bandw, thr + bandw, key);
    float front = 1.0 - smoothstep(0.0, bandw * 2.5, abs(key - thr));

    vec3 col = mix(dead, live, alive);

    // burning front: the pixel's own colour driven hot
    col = satPush(col, 1.0 + 1.4 * front);
    col *= 1.0 + 2.4 * front;

    // dissolving removes lit area, so hold the total up through the middle
    col *= 1.0 + EXPOSURE * pa * (1.0 - black);
    col *= 1.0 - black;

    // The framework's gamma uniform climbs to ~10 near the end and was
    // crushing the dissolve to black from mid-animation. Only let it bite
    // inside the blackout phase; the shader owns the brightness before that.
    float outGamma = mix(1.0, max(gamma, 1.0), smoothstep(BLACK_START, 1.0, p));
    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(outGamma)), 1.0);
}
