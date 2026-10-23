#extension GL_OES_EGL_image_external : require
#extension GL_OES_standard_derivatives : enable

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

// =====================================================================
//  Screen-off dissolve. Nothing synthetic is drawn -- every structure on
//  screen is derived from the screenshot's own luminance gradient field.
//
//  The two earlier attempts (tiled tree SDF, chirp moire) both used a
//  pattern that is a function of screen position only. Such a pattern
//  looks identical over any screenshot, which is what makes it read as an
//  overlay rather than as the UI dissolving -- and warping the image by
//  its gradient does not help, since that gradient is equally
//  content-independent. Content driving the reveal SCHEDULE is not enough;
//  it has to drive the GEOMETRY.
//
//  Phases (progress p = 1 - opacity, 1200ms total):
//    0.00-0.15  barely anything. An instant change reads as a filter
//               switching on. At p=0 the output is the screenshot exactly.
//    0.15-0.60  flat regions bleed toward nearby structure; edges streak
//               along their own tangent into light trails, with a growing
//               per-channel offset so the image separates into its own
//               colour components rather than being tinted by ours.
//    0.40-0.90  dissolve ordered by edge strength -- backgrounds go first,
//               text and borders last, leaving a lit skeleton of the UI.
//    0.90-1.00  blackout, and only here.
//
//  Brightness is deliberately pushed UP through the middle. Dissolving
//  removes lit area, so a fade that only ever subtracts light bottoms out
//  long before the blackout -- which is why the chirp version went black
//  almost immediately once gamma crushed what was left.
// =====================================================================

// ---------------- timeline ----------------
#define DISSOLVE_END  0.90   // dissolve essentially complete here
#define BLACK_START   0.90   // blackout confined to the last 10%
#define TAPS          9      // streak samples. 7 if you need the fill rate.

// ---------------- look ----------------
#define GRAD_RAD_MIN  1.5    // sobel radius in px at the start
#define GRAD_RAD_MAX  5.0    // ... and at the end. Growing = coarsening.
#define EDGE_GAIN     7.0    // how readily something counts as structure
#define STREAK_PX    70.0    // max trail length, pixels
#define BLEED_PX     26.0    // how far flat areas creep toward structure
#define CHROMA        0.38   // per-channel tap offset -> colour separation
#define NOISE_W       0.15   // see note below -- do not raise much
#define EXPOSURE      1.7    // mid-dissolve brightness lift

float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
vec3  fetch(vec2 uv){ return texture2D(texUnit, clamp(uv, 0.0, 1.0)).rgb; }
float lumAt(vec2 uv){ return luma(fetch(uv)); }

float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float vnoise(vec2 p){
    vec2 i = floor(p), f = fract(p);
    vec2 u = f*f*(3.0 - 2.0*f);
    return mix(mix(hash(i),               hash(i + vec2(1.0, 0.0)), u.x),
               mix(hash(i + vec2(0.0,1.0)), hash(i + vec2(1.0,1.0)), u.x), u.y);
}

float fbm3(vec2 p){
    float v = 0.0, a = 0.5;
    for (int i = 0; i < 3; i++){ v += a*vnoise(p); p = p*2.07 + 11.3; a *= 0.52; }
    return v * 1.117;
}

// saturation only -- no hue rotation. Pushing a pixel's own hue harder
// keeps it recognisably part of the UI; rotating it makes it ours.
vec3 satPush(vec3 c, float s){ return mix(vec3(luma(c)), c, s); }

// Sobel over the screenshot. Radius in texels, grown with progress so the
// structure the dissolve follows gets coarser as it advances.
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

// Directional smear with a per-channel tap bias. Same fetches serve all
// three channels, so the chromatic split is free: red accumulates from
// +dir, blue from -dir, and the image comes apart into its own components.
vec3 streak(vec2 uv, vec2 dir, float lenPx, vec2 texel){
    vec3 acc  = vec3(0.0);
    vec3 wsum = vec3(0.0);
    for (int i = 0; i < TAPS; i++){
        float f = (float(i) / float(TAPS - 1)) * 2.0 - 1.0;   // -1 .. 1
        vec3 s = fetch(uv + dir * (f * lenPx) * texel);
        vec3 w = vec3(
            max(0.0, 1.0 - abs(f - CHROMA) * 1.5),
            max(0.0, 1.0 - abs(f)          * 1.3),
            max(0.0, 1.0 - abs(f + CHROMA) * 1.5)
        );
        acc  += s * w;
        wsum += w;
    }
    return acc / max(wsum, vec3(1e-4));
}

void main(){
    vec2 texel = fwidth(UV);              // per-pixel UV step, aspect-correct
    float p = clamp(1.0 - opacity, 0.0, 1.0);

    float pa    = pow(clamp(p / DISSOLVE_END, 0.0, 1.0), 1.25); // slow start
    float black = smoothstep(BLACK_START, 1.0, p);

    vec2 gradRad = texel * mix(GRAD_RAD_MIN, GRAD_RAD_MAX, pa);
    vec2 g    = contentGradient(UV, gradRad);
    float gLen = length(g);
    vec2 gDir = gLen > 1e-6 ? g / gLen : vec2(0.0, 1.0);
    vec2 tDir = vec2(-gDir.y, gDir.x);            // along the edge, not across
    float edge = clamp(gLen * EDGE_GAIN, 0.0, 1.0);

    // Flat regions creep toward whatever structure is nearest; edges hold
    // their position. This is what stops backgrounds from just dimming.
    vec2 bleed = gDir * (BLEED_PX * pa * pa * (1.0 - edge)) * texel;

    // Streak along the edge tangent: strokes draw themselves out into
    // trails, flat fields barely move.
    float lenPx = STREAK_PX * pa * mix(0.15, 1.0, edge);
    vec3 smeared = streak(UV + bleed, tDir, lenPx, texel);

    // ---- WHEN each pixel goes: its own structure decides ----------------
    // Weighted hard toward edge strength, so text and borders are the last
    // things burning. The fbm term only breaks up ties between pixels whose
    // content is near-identical -- keep NOISE_W small, since a smooth
    // spatially-correlated field driving reveal timing is a wave by
    // construction, which is the bug you already hit once.
    float key = clamp(0.30 * luma(smeared) + 0.95 * edge, 0.0, 1.0);
    key = mix(key, key * 0.5 + fbm3(UV * 7.0) * 0.5, NOISE_W);

    float thr   = mix(-0.10, 1.15, pa);
    float band  = clamp(fwidth(key) * 2.0 + 0.035, 0.02, 0.20);
    float alive = smoothstep(thr - band, thr + band, key);
    float front = 1.0 - smoothstep(0.0, band * 2.5, abs(key - thr));

    // ---- the front is the pixel's OWN colour driven hot -----------------
    // No palette, no tint. Saturation push plus gain, so the burning edge is
    // recognisably the thing that was there.
    vec3 col = smeared;
    col = satPush(col, 1.0 + 1.3 * front);
    col *= 1.0 + 2.2 * front;
    col *= alive;

    // Dissolving removes lit area. Hold the total up instead of letting it
    // sag -- the image runs hotter as it comes apart, and only the last 10%
    // takes it down.
    col *= 1.0 + EXPOSURE * pa * (1.0 - black);
    col *= 1.0 - black;

    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(max(gamma, 0.05))), 1.0);
}
