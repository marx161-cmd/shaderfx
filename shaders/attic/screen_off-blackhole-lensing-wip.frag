#extension GL_OES_EGL_image_external : require
#extension GL_OES_standard_derivatives : enable

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

// ---- A genuinely different effect from the fractal-dissolve family: a
// raymarched, Kerr-ish gravitational lens. Deliberately NOT content-coupled
// anywhere -- every input here is pixel position + time (progress), exactly
// the "smooth analytic" category that never had an aliasing problem, unlike
// everything in the fractal-dissolve line. Per-pixel, we integrate a light
// ray's path as it bends through curved space (real multi-step marching,
// not a one-shot closed-form warp) and sample the ORIGINAL screenshot at
// wherever that bent ray actually came from -- real lensing distortion,
// multiple-imaging near the photon sphere, an event horizon that swallows
// rays outright, and a spin term that skews the bending asymmetrically
// (the signature Kerr "frame dragging" look, not a symmetric funnel). ----

const int   STEPS      = 56;   // integration steps -- headroom exists, don't cheap out
const float STEP_SIZE  = 0.028;
const float SPIN       = 0.55; // Kerr spin parameter -- asymmetric swirl, not a plain funnel
const float DISK_INNER = 1.6;  // accretion disk inner radius (in units of horizon radius)
const float DISK_OUTER = 4.2;

vec3 pal(float x){
    return vec3(0.55, 0.35, 0.20)
         + vec3(0.45, 0.35, 0.30) * cos(6.28318 * (x + vec3(0.0, 0.12, 0.24)));
}

void main(){
    vec2 texel = fwidth(UV);
    float aspect = texel.x / max(texel.y, 1e-9);

    float progress = clamp(1.0 - opacity, 0.0, 1.0);

    // event horizon grows through most of the transition, front-loaded like
    // the earlier "hold at full effect, then snap" technique that worked
    // well before -- fully formed well before the very end, not smeared
    // linearly across the whole 1200ms.
    float growth = pow(clamp(progress / 0.55, 0.0, 1.0), 0.55);
    float rs = mix(0.001, 0.16, growth);

    vec2 p = (UV - 0.5) * vec2(1.0 / aspect, 1.0);
    vec2 bh = vec2(0.0, 0.0);

    vec2 pos = p;
    vec2 vel = vec2(0.0);
    float diskGlow = 0.0;
    bool absorbed = false;

    // Photon-ring accumulator: real photon rings are bright because a ray
    // passing near the photon sphere can wind partway (or fully) around the
    // hole before escaping, so it effectively samples the background from
    // several different bent angles along one path -- multiple faint real
    // images stacking into one bright ring. Sampling texUnit at every step
    // where the ray is near that radius (instead of painting a flat colour
    // on the final position only) is what makes the ring's brightness AND
    // colour actually come from real on-screen content.
    vec3  ringAccum  = vec3(0.0);
    float ringWeight = 0.0;

    for (int i = 0; i < STEPS; i++){
        vec2 toCenter = bh - pos;
        float r = length(toCenter);
        if (r < rs){ absorbed = true; break; }

        vec2 dir = toCenter / max(r, 1e-4);
        vec2 perp = vec2(-dir.y, dir.x) * SPIN;          // frame-dragging swirl
        float pull = (rs * rs) / max(r * r, 1e-4);
        vec2 accel = (dir + perp) * pull;

        vel += accel * STEP_SIZE;
        pos += vel * STEP_SIZE;

        // crude accretion disk: reward passes close to the equatorial band
        // at disk radius, brighter with orbital speed (closer = hotter)
        float rNow = length(pos - bh);
        float diskBand = 1.0 - smoothstep(0.0, 0.035, abs(pos.y - bh.y));
        float diskRadius = smoothstep(rs * DISK_INNER, rs * DISK_INNER * 1.3, rNow)
                          * (1.0 - smoothstep(rs * DISK_OUTER, rs * DISK_OUTER * 1.3, rNow));
        diskGlow += diskBand * diskRadius * (1.0 / max(rNow, 1e-3)) * STEP_SIZE * 2.2;

        float ringProximity = exp(-pow((rNow - rs * 1.25) / (rs * 0.35), 2.0));
        vec2  ringUV = clamp(pos * vec2(aspect, 1.0) + 0.5, 0.0, 1.0);
        vec2  ef     = smoothstep(0.0, 0.05, ringUV) * smoothstep(0.0, 0.05, 1.0 - ringUV);
        float w      = ringProximity * ef.x * ef.y;
        ringAccum  += texture2D(texUnit, ringUV).rgb * w;
        ringWeight += w;
    }

    vec3 col;
    if (absorbed){
        col = vec3(0.0);
    } else {
        vec2 sampleUV = pos * vec2(aspect, 1.0) + 0.5;
        // outside the original frame, the bent ray is looking at "empty
        // space" -- fade to black rather than wrapping/mirroring, reads as
        // void instead of a repeating tile artifact
        vec2 edgeFade = smoothstep(0.0, 0.06, sampleUV) * smoothstep(0.0, 0.06, 1.0 - sampleUV);
        float inFrame = edgeFade.x * edgeFade.y;
        col = texture2D(texUnit, clamp(sampleUV, 0.0, 1.0)).rgb * inFrame;
    }

    col += pal(diskGlow * 0.6 + progress * 0.3) * diskGlow;

    // photon-ring highlight: brightness AND colour both come from the real
    // accumulated samples above -- no flat painted colour anywhere. A ray
    // that spent more of its path near the photon sphere (higher
    // ringWeight) genuinely picked up more real image content, so it's
    // brighter for a real reason, and its colour is whatever content it
    // actually passed near, not a constant.
    if (ringWeight > 0.001){
        col += (ringAccum / ringWeight) * clamp(ringWeight * 0.9, 0.0, 2.0);
    }

    float snap = 1.0 - smoothstep(0.90, 1.0, progress);
    col *= snap;

    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(max(gamma, 0.05))), 1.0);
}
