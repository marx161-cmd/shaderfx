#extension GL_OES_EGL_image_external : require
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif

uniform samplerExternalOES texUnit;
uniform float opacity; // 1.0 (on) -> 0.0 (off)
uniform float gamma;
varying vec2 UV;

vec3 neonPalette(float t) {
    vec3 cDark    = vec3(0.01, 0.005, 0.03);
    vec3 cTeal    = vec3(0.0, 0.95, 0.65);
    vec3 cMagenta = vec3(1.0, 0.05, 0.45);
    if (t < 0.5) {
        return mix(cDark, cTeal, smoothstep(0.0, 0.5, t));
    }
    return mix(cTeal, cMagenta, smoothstep(0.5, 1.0, t));
}

void main() {
    float progress = 1.0 - opacity; // 0.0 -> 1.0

    // Front-load the transformation into roughly the first 60% of the fade
    // so it's clearly visible while the screen is still bright -- running
    // it across the full timeline just competes with the opacity fade and
    // reads as "fade to black with a flicker."
    float burst = pow(clamp(progress / 0.6, 0.0, 1.0), 0.6);

    vec3 sceneRaw = texture2D(texUnit, UV).rgb;

    // This pixel's own screen color IS the Julia c parameter.
    vec2 c = (sceneRaw.rg - 0.5) * (3.2 * burst);

    vec2 z = vec2(0.0);
    float n = 0.0;
    const float MAX_ITER = 50.0;
    for (float i = 0.0; i < MAX_ITER; i++) {
        z = vec2(z.x * z.x - z.y * z.y, 2.0 * z.x * z.y) + c;
        if (dot(z, z) > 4.0) {
            n = i;
            break;
        }
    }
    if (n < 0.5) {
        n = MAX_ITER; // never escaped -> bounded/interior
    }
    float norm = n / MAX_ITER;

    // Escape structure displaces the actual sample coordinate, so real UI
    // content (text edges, icons) visibly warps/melts instead of being
    // replaced by an unrelated color field.
    vec2 melt = vec2(cos(norm * 23.0), sin(norm * 19.0)) * burst * 0.05;
    vec3 scene = texture2D(texUnit, UV + melt).rgb;

    // Bounded/interior points (never escaped) fall toward void black; the
    // escape boundary gets vivid neon detail -- conventional fractal look.
    vec3 fractalTint = neonPalette(fract(norm * 3.0 + progress * 0.4));
    fractalTint *= 1.0 - smoothstep(0.85, 1.0, norm);

    // Multiplicative tint keeps underlying luminance/edges visible through
    // it, rather than covering the content outright.
    vec3 blended = mix(scene, scene * fractalTint * 2.2, burst);

    // Full brightness through ~90% of the transition, then a rapid drop to
    // black in the final ~10% -- decoupled from the raw (linear) opacity
    // value on purpose, so the fractal detail isn't gradually washed out by
    // dimming while it's still forming.
    float snap = 1.0 - smoothstep(0.9, 1.0, progress);
    vec3 toned = pow(max(blended, 0.0) * snap, vec3(gamma));
    gl_FragColor = vec4(toned, 1.0);
}
