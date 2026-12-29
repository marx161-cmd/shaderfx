#extension GL_OES_EGL_image_external : require
#extension GL_OES_standard_derivatives : enable

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

// =====================================================================
//  SHATTER v3 (2026-12-03): glass-like layout. v2 looked "uniform and orderly"
//  (owner): shards now live on a LOG-POLAR Voronoi around the impact = radial cracks
//  + rings, splinters near the impact, big slabs far out (conformal map, so shards
//  stay roughly square and crack widths convert to px by r/KA). Plus per-shard and
//  per-crack randomness (width, brightness, colour, break-off order, flight). The screen cracks from an impact point, the
//  cracks are GLITCHING lines (stepped flicker, RGB split, datamosh shift),
//  then the shards break off one by one -- nearest the impact first --
//  tilt, drop and fall AWAY into the dark (shrink toward their own centre).
//
//  Rules carried over from the earlier screen-off work:
//   * warp the real content, never replace it: every shard shows the real
//     screenshot, moved; only the crack light is our own colour (so dark
//     screens still get a visible event).
//   * nothing finer than ~6 px moves on its own (no grain / snow).
//   * one big readable motion (physicality over detail).
//   * no clock uniform: everything is a function of p = real elapsed time.
//   * stateless: shard positions are analytic in p; for each pixel we search
//     the 3x3 nearby shards and invert their transform (shrinking + small
//     drift never makes a shard reach further than one cell).
//
//  Timeline (p = real elapsed fraction; length set by the hook):
//    0.00-0.03  untouched
//    0.03-0.22  impact flash + cracks race outward, glitching
//    0.18-0.73  shards detach in order of distance from the impact
//    each shard: falls for FALL_LEN (tilt, drop, shrink, dim, glowing rim)
//    0.93-1.00  last light out, black
// =====================================================================

#define NRAYS       17.0              // shards around the impact (per ring)
#define KA          2.7056            // = NRAYS / 2pi: conformal (square-ish shards)
#define R0          48.0              // px, the splinter core around the impact
#define IMPACT      vec2(0.47, 0.61)  // UV of the impact (y up), a bit off-centre
#define T_IMPACT    0.03
#define T_CRACKED   0.24              // cracks reach the farthest corner
#define T_DETACH0   0.17
#define DETACH_SPAN 0.42
#define DETACH_JIT  0.16              // big: break-off order is only roughly by distance
#define FALL_LEN    0.27
#define T_BLACK     0.95

#define CRACK_W     2.0               // px, core of a crack line (x 0.4 .. 2.2 per segment)
#define CRACK_GLOW  8.0               // px, glow falloff
#define RIM_W       3.0               // px, lit rim of a falling shard
#define SPIN        1.3               // rad, max tilt while falling
#define DROP        0.7               // shard sizes, max drop while falling
#define PUSH        0.35              // shard sizes, blown outward from the impact
#define SHRINK      0.93
#define GLITCH_STEPS 40.0
#define CHROMA_PX   7.0
#define MOSH_PX     26.0
#define DOWN        -1.0              // UV y direction of "down" (same as v3's DRIP_DIR)

vec3 fetch(vec2 uv){ return texture2D(texUnit, clamp(uv, 0.0, 1.0)).rgb; }
float hash1(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
vec2  hash2(vec2 p){
    return fract(sin(vec2(dot(p, vec2(127.1, 311.7)), dot(p, vec2(269.5, 183.3)))) * 43758.5453);
}
vec2 wrapC(vec2 c){ return vec2(c.x, mod(c.y, NRAYS)); }          // cell id with the angle wrapped

// screen px <-> log-polar "w" space around the impact
vec2 toW(vec2 x, vec2 imp){
    vec2 d = x - imp;
    float r = max(length(d), R0);
    return vec2(log(r / R0) * KA, (atan(d.y, d.x) / 6.2831853 + 0.5) * NRAYS);
}
vec2 fromW(vec2 w, vec2 imp){
    float r = R0 * exp(w.x / KA);
    float a = (w.y / NRAYS - 0.5) * 6.2831853;
    return imp + r * vec2(cos(a), sin(a));
}
vec2 seedW(vec2 c){ return c + 0.04 + 0.92 * hash2(wrapC(c)); }

void voro(vec2 w, out vec2 c1, out vec2 c2, out float d1, out float d2){
    vec2 b = floor(w);
    d1 = 1e9; d2 = 1e9; c1 = b; c2 = b;
    for (int j = -1; j <= 1; j++){
        for (int i = -1; i <= 1; i++){
            vec2 c = b + vec2(float(i), float(j));
            float d = length(seedW(c) - w);
            if (d < d1){ d2 = d1; c2 = c1; d1 = d; c1 = c; }
            else if (d < d2){ d2 = d; c2 = c; }
        }
    }
}
float edgeDistW(vec2 w, vec2 a, vec2 b){ return abs(dot(w - 0.5 * (a + b), normalize(b - a))); }
bool sameCell(vec2 a, vec2 b){ vec2 d = abs(wrapC(a) - wrapC(b)); return d.x < 0.5 && (d.y < 0.5 || d.y > NRAYS - 0.5); }

float detachT(vec2 c, float rings){
    vec2 h = hash2(wrapC(c) + 7.1);
    float dn = clamp(seedW(c).x / rings, 0.0, 1.0);
    float t = T_DETACH0 + DETACH_SPAN * pow(dn, 0.8) + DETACH_JIT * h.x;
    t += 0.14 * step(0.86, h.y);                               // a few stubborn shards hang on
    return min(t, 0.97 - FALL_LEN);
}
vec2 rot(vec2 v, float a){ float c = cos(a), s = sin(a); return vec2(c*v.x - s*v.y, s*v.x + c*v.y); }

void main(){
    vec2 texel = fwidth(UV);
    vec2 res   = 1.0 / max(texel, vec2(1e-6));
    vec2 x     = UV * res;
    vec2 imp   = IMPACT * res;
    float maxR = length(max(imp, res - imp));
    float rings = log(maxR / R0) * KA;

    float f = sqrt(clamp(1.0 - opacity, 0.0, 1.0));
    float p = acos(clamp(1.0 - 2.0 * f, -1.0, 1.0)) / 3.14159265;
    float gs = floor(p * GLITCH_STEPS);

    // ---- which shard covers this pixel now? (3x3 in w space, invert each transform)
    vec2 b = floor(toW(x, imp));
    float bestU = 2.0;
    vec2 bestCell = b, bestY = x;
    for (int j = -1; j <= 1; j++){
        for (int i = -1; i <= 1; i++){
            vec2 c  = b + vec2(float(i), float(j));
            vec2 sW = seedW(c);
            vec2 s  = fromW(sW, imp);
            float L = length(s - imp) / KA + 6.0;                // this shard's size, px
            vec2 h  = hash2(wrapC(c) + 3.3);
            float u = clamp((p - detachT(c, rings)) / FALL_LEN, 0.0, 1.0);
            float e = u * u;
            float k = 1.0 - SHRINK * e;
            float a = (h.x - 0.5) * 2.0 * SPIN * e;
            vec2 out_ = normalize(s - imp + 1e-3);
            vec2 drift = (vec2((h.y - 0.5) * 0.8, DOWN) * DROP + out_ * PUSH * (0.3 + h.x)) * L * e;
            vec2 y = rot(x - s - drift, -a) / max(k, 0.02) + s;
            vec2 c1, c2; float d1, d2;
            voro(toW(y, imp), c1, c2, d1, d2);
            if (sameCell(c1, c) && u < bestU){ bestU = u; bestCell = c; bestY = y; }
        }
    }

    vec3 col = vec3(0.0);
    if (bestU < 1.0){
        float u = bestU;
        float k = 1.0 - SHRINK * u * u;
        vec2 wY = toW(bestY, imp);
        vec2 c1, c2; float d1, d2;
        voro(wY, c1, c2, d1, d2);
        float pxPerW = max(length(bestY - imp), R0) / KA;
        float eD = edgeDistW(wY, seedW(c1), seedW(c2)) * pxPerW * k;  // px on screen to the shard edge

        float rCrack = maxR * clamp((p - T_IMPACT) / (T_CRACKED - T_IMPACT), 0.0, 1.0);
        float segH  = hash1(wrapC(c1) * 1.31 + wrapC(c2) * 0.77);         // fixed per crack segment
        float cracked = step(length(fromW(seedW(bestCell), imp) - imp), rCrack + 40.0);
        vec2 jit = (hash2(wrapC(bestCell) + 1.3) - 0.5) * 4.0 * cracked;
        vec3 sh = fetch((bestY + jit) / res);
        sh *= 1.0 + (hash1(wrapC(bestCell) + 5.5) - 0.5) * 0.25 * cracked;

        // ---- crack lines: width, light and colour differ per segment ----------
        float reached = smoothstep(rCrack, rCrack - 100.0, length(x - imp) + 80.0 * segH);
        float seg = hash1(wrapC(c1) * 1.31 + wrapC(c2) * 0.77 + gs);
        float on  = step(0.25 + 0.3 * segH, seg);
        vec2 nrm  = normalize(fromW(seedW(c2), imp) - fromW(seedW(c1), imp) + 1e-3);
        float w   = CRACK_W * (0.4 + 1.8 * segH * segH);
        float hot = 0.35 + 1.3 * hash1(wrapC(c2) + wrapC(c1) * 2.1);

        float nearC = (1.0 - smoothstep(0.0, MOSH_PX, eD)) * reached * (1.0 - u);
        float blockRow = floor(x.y / 14.0);
        float sh1 = (hash1(vec2(blockRow, gs)) - 0.5) * 2.0 * MOSH_PX * step(0.55, hash1(vec2(blockRow * 3.1, gs + 1.0)));
        sh = mix(sh, fetch((bestY + vec2(sh1, 0.0)) / res), nearC * 0.85);

        vec2 cs = nrm * CHROMA_PX * (0.5 + seg);
        vec3 split = vec3(fetch((bestY + cs) / res).r, fetch(bestY / res).g, fetch((bestY - cs) / res).b);
        float core = 1.0 - smoothstep(w * 0.5, w, eD);
        float glow = exp(-eD / (CRACK_GLOW * (0.5 + segH)));
        float pick = hash1(wrapC(c1) + wrapC(c2) + 2.0);
        vec3 tint = pick < 0.45 ? vec3(0.25, 1.0, 0.95) : (pick < 0.85 ? vec3(1.0, 0.25, 0.75) : vec3(1.0, 0.95, 0.9));
        float lineI = reached * on * hot * (1.0 - smoothstep(0.0, 0.5, u));
        sh = mix(sh, split * 1.6, clamp(glow * 1.4, 0.0, 1.0) * lineI);
        sh += tint * (core * 1.6 + glow * 0.55) * lineI;

        // ---- falling: lit rim, dimming into the dark ----------------------------
        float rim = (1.0 - smoothstep(0.0, RIM_W, eD)) * step(0.001, u);
        float rimOn = step(0.35, hash1(wrapC(bestCell) + gs * 0.37));
        sh += tint * rim * rimOn * 1.3 * (1.0 - u);
        sh *= mix(1.0, 0.0, smoothstep(0.35, 1.0, u));
        col = sh;
    }

    float fl = exp(-length(x - imp) / 70.0) * smoothstep(T_IMPACT, T_IMPACT + 0.01, p) * (1.0 - smoothstep(T_IMPACT + 0.01, T_IMPACT + 0.08, p));
    col += vec3(0.8, 1.0, 1.0) * fl * 2.0;

    float black = smoothstep(T_BLACK, 1.0, p);
    col *= 1.0 - black;
    float outGamma = mix(1.0, max(gamma, 1.0), black);
    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(outGamma)), 1.0);
}
