#extension GL_OES_EGL_image_external : require

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

// ---- Digital glitch / screen tear. Deliberately the opposite design goal
// from every other shader in this project: those needed smoothness and
// coherence to avoid looking broken. This one WANTS to look broken -- block
// tearing, channel split, corrupted noise blocks, dropped scanlines. No
// content-coupling risk here either way: everything is driven by UV
// position + a quantized progress step, never by a per-pixel content
// derivative, so none of the aliasing problems from the fractal-dissolve
// line apply. ----

float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

void main(){
    float progress = clamp(1.0 - opacity, 0.0, 1.0);

    // Quantized "glitch frame" index -- jumps between discrete states
    // instead of smoothly interpolating. That discontinuity is what makes
    // this read as digital corruption rather than a smooth wobble; glitch
    // rate accelerates as the fade progresses.
    float frameRate = mix(5.0, 34.0, progress);
    float frame = floor(progress * frameRate);

    vec2 uv = UV;

    // ---- block-row horizontal tear: each row-band independently offset ----
    float bandCount = mix(8.0, 46.0, progress);
    float bandId = floor(uv.y * bandCount);
    float tearRoll   = hash(vec2(bandId, frame));
    float tearChance = mix(0.12, 0.80, progress);
    float tearDir    = hash(vec2(bandId, frame + 7.3)) * 2.0 - 1.0;
    float tearAmt    = step(1.0 - tearChance, tearRoll) * tearDir;
    uv.x += tearAmt * mix(0.02, 0.55, progress);

    // ---- occasional whole-block displacement (repeat/scramble a region) ----
    float blockRow  = floor(uv.y * 9.0);
    float blockSeed = hash(vec2(blockRow, frame * 1.7));
    float blockChance = mix(0.0, 0.30, progress);
    if (blockSeed > 1.0 - blockChance){
        float scramble = 1.0 + hash(vec2(frame, blockRow)) * 3.0;
        uv = fract(uv * scramble);
    }

    uv = clamp(uv, 0.0, 1.0);

    // ---- RGB channel split, grows with progress ----
    float split = mix(0.0, 0.035, progress) * (0.5 + 0.5 * hash(vec2(frame, 3.1)));
    vec3 col;
    col.r = texture2D(texUnit, clamp(uv + vec2(split, 0.0), 0.0, 1.0)).r;
    col.g = texture2D(texUnit, uv).g;
    col.b = texture2D(texUnit, clamp(uv - vec2(split, 0.0), 0.0, 1.0)).b;

    // ---- dropped/darkened scanlines, more as progress climbs ----
    float lineId   = floor(uv.y * 380.0);
    float lineDrop = step(0.72, hash(vec2(lineId, frame)));
    col *= mix(1.0, 0.12, lineDrop * mix(0.0, 1.0, progress));

    // ---- corrupted blocks: mostly REAL content pasted from the wrong place
    // (the actual signature of data corruption -- a memory read from the
    // wrong address), not flat colour swatches. Row height and column count
    // both vary per row (irregular block sizes, not a uniform tilemap), and
    // each row's tile grid is offset horizontally so adjacent rows don't
    // line up into a checkerboard.
    float rowId      = floor(uv.y * 46.0);
    float rowWidthMul = mix(0.4, 3.0, hash(vec2(rowId, frame * 0.7)));
    float rowXOffset  = hash(vec2(rowId, frame * 2.3));
    vec2  tile = vec2(floor((uv.x + rowXOffset) * 26.0 / rowWidthMul), rowId);

    float corruptRoll   = hash(tile + frame * 13.7);
    float corruptChance = mix(0.0, 0.32, progress);
    if (corruptRoll > 1.0 - corruptChance){
        float kind = hash(tile + frame * 3.3);
        if (kind > 0.22){
            // wrong data pasted here -- real pixels sampled from a jumped
            // offset, the dominant look of real corruption
            vec2 srcOffset = (vec2(hash(tile + frame * 5.1), hash(tile + frame * 9.3)) - 0.5) * 0.7;
            col = texture2D(texUnit, clamp(uv + srcOffset, 0.0, 1.0)).rgb;
        } else {
            // rarer: true flat garbage, not the majority case
            vec3 noiseCol = vec3(hash(tile + frame), hash(tile + frame + 19.1), hash(tile + frame + 47.7));
            col = mix(col, noiseCol, 0.88);
        }
    }

    // ---- overall grain, increasing with progress ----
    float grain = hash(uv * vec2(960.0, 2140.0) + frame * 91.7);
    col += (grain - 0.5) * mix(0.02, 0.30, progress);

    // hard cut to black right at the very end, same pattern as the other
    // shaders in this module -- a clean stop rather than fading the noise out
    float snap = 1.0 - smoothstep(0.93, 1.0, progress);
    col *= snap;

    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(max(gamma, 0.05))), 1.0);
}
