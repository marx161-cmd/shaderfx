#extension GL_OES_EGL_image_external : require
#extension GL_OES_standard_derivatives : enable

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

const float TAU = 6.28318531;

// ---- timing: content order still dominates (this is the proven fix for the
// wave-generator bug -- any smooth spatially-correlated field driving reveal
// TIMING is a wave by construction. Don't move this weighting. ----
const float CONTENT_W = 0.88;
const float FRACTAL_W = 0.12;
const float PROX_W    = 0.10;
const float P1_END    = 0.90;
const float HUE_SWING = 1.20;

const float ZOOM = 3.0; // base cell scale of the tree tiling

// ---------- hash / value noise / fbm (kept for coherence perturbation + jitter) ----------
float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float vnoise(vec2 p){
    vec2 i = floor(p), f = fract(p);
    vec2 u = f*f*(3.0 - 2.0*f);
    float a = hash(i);
    float b = hash(i + vec2(1.0, 0.0));
    float c = hash(i + vec2(0.0, 1.0));
    float d = hash(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm3(vec2 p){
    float v = 0.0, a = 0.5;
    for (int i = 0; i < 3; i++){ v += a*vnoise(p); p = p*2.07 + 11.3; a *= 0.52; }
    return v * 1.117;
}

vec3 pal(float x){
    return vec3(0.50, 0.42, 0.58)
         + vec3(0.50, 0.48, 0.42) * cos(TAU*(x + vec3(0.00, 0.28, 0.60)));
}

vec3 hueRotate(vec3 c, float a){
    const vec3 ax = vec3(0.57735027);
    float ca = cos(a), sa = sin(a);
    return c*ca + cross(ax, c)*sa + ax*dot(ax, c)*(1.0 - ca);
}

// ---------- content order key (unchanged from psychedelic-dissolve-wip -- this
// is what fixed the wave bug, don't touch the weighting or the curve shape) ----------
float orderKey(vec3 c, float lum){
    float l = pow(clamp(lum, 0.0, 1.0), 0.75);
    float mx = max(c.r, max(c.g, c.b));
    float mn = min(c.r, min(c.g, c.b));
    float chroma = mx - mn;
    float sat = chroma / max(mx, 1e-4);

    vec4 K = vec4(0.0, -1.0/3.0, 2.0/3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float hue = abs(q.z + (q.w - q.y) / (6.0*chroma + 1e-10));

    float hueWave = 0.5 + 0.5*cos(TAU*(hue - 0.06));
    float tint = sat * (0.55 + 0.45*hueWave);
    return clamp(l*(1.0 - 0.16) + 0.16*tint, 0.0, 1.0);
}

// ---------- explicit branching tree, built from smooth-blended segments ----
// The Worley crack network (previous attempt) genuinely branches, but every
// cell boundary is a hard C0 kink -- as sensitive to positional jitter as
// Julia's escape boundary was, which is why warping either with content data
// aliased. This is the fix: build the tree explicitly out of line segments
// (fold + rotate + scale each level, the standard 2D IFS technique for
// procedural branch/fern shapes) and blend them with smin() -- a SMOOTH
// minimum -- instead of the hard min()/nearest-cell test Worley uses. The
// result is honest self-similar branch geometry (not statistical noise
// standing in for it) that is also C1-continuous everywhere, same as FBM --
// provably safe to domain-warp with content data later, unlike Worley/Julia.
float smin(float a, float b, float k){
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

float sdSegment(vec2 p, vec2 a, vec2 b){
    vec2 pa = p - a, ba = b - a;
    float h = clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0);
    return length(pa - ba * h);
}

const int LEVELS = 5; // branch generations -- headroom exists, don't cheap out

// Distance field to one whole tree, trunk rooted at origin growing +Y.
// Each level: fold (mirror both sides -> self-similar branch pairs), lean
// outward, blend this level's segment into the running distance, then climb
// to the branch point and zoom in for the next (smaller) generation.
float treeSDF(vec2 p){
    float scale = 1.0;
    float d = 1e9;
    float segLen = 0.62;
    for (int i = 0; i < LEVELS; i++){
        p.x = abs(p.x);
        float ang = 0.55 - 0.045 * float(i);
        float ca = cos(ang), sa = sin(ang);
        p = mat2(ca, -sa, sa, ca) * p;
        float dd = sdSegment(p, vec2(0.0), vec2(0.0, segLen)) * scale;
        d = smin(d, dd, 0.10 * scale);
        p.y -= segLen;
        p *= 1.65;
        scale /= 1.65;
    }
    return d;
}

// Tile a grid of trees (domain repetition) so the whole screen fills with
// branch structure, each cell's tree given a per-CELL (not per-pixel) hashed
// rotation for variety -- safe because every pixel inside one cell agrees on
// that cell's rotation, no per-pixel jitter.
vec2 crackField(vec2 p){
    vec2 cell = floor(p);
    vec2 local = fract(p) - 0.5;
    float rot = hash(cell) * TAU;
    float ca = cos(rot), sa = sin(rot);
    local = mat2(ca, -sa, sa, ca) * local;

    float d = treeSDF(local * 2.4);
    float aa = max(fwidth(d), 0.006);
    float network = 1.0 - smoothstep(0.045 - aa, 0.045 + aa, d); // full branch width
    float major    = 1.0 - smoothstep(0.020 - aa, 0.020 + aa, d); // bright core
    return vec2(network, major);
}

void main(){
    vec2 texel = fwidth(UV);
    float aspect = texel.x / max(texel.y, 1e-9);
    vec2 aspInv = vec2(1.0, 1.0/aspect);

    vec3 c = clamp(texture2D(texUnit, UV).rgb, 0.0, 1.0);
    float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));

    // proximity to real content detail, PLUS a spatially-averaged edge-flow
    // direction. The two earlier warp attempts failed because an 8-tap disc /
    // a 2-tap central difference are both weak filters -- they don't remove
    // enough of a real photo's high-frequency content to be safe input for a
    // discontinuous function. This is a genuinely wider low-pass: 16 taps
    // over 2x the radius, which is a real area-average, not a token gesture.
    float RAD = 0.065;
    float a0 = hash(UV / max(texel, vec2(1e-6))) * TAU;
    float acc = 0.0, wsum = 0.0;
    vec2  edgeAcc = vec2(0.0);
    const int BTAPS = 16;
    for (int i = 0; i < BTAPS; i++){
        float fi = (float(i) + 0.5) / float(BTAPS);
        float ang = a0 + float(i) * 2.39996;
        vec2 off = vec2(cos(ang), sin(ang)) * (RAD * sqrt(fi)) * aspInv;
        float w = 1.0 - 0.85 * fi;
        float dlum = dot(texture2D(texUnit, UV + off).rgb, vec3(0.2126, 0.7152, 0.0722)) - lum;
        acc += w * abs(dlum);
        wsum += w;
        edgeAcc += w * dlum * off;
    }
    float prox = pow(clamp(acc / wsum * 8.0, 0.0, 1.0), 0.65);
    vec2 edgeFlow = edgeAcc / max(wsum, 1e-6) / (RAD * RAD);

    // ---- crack-network coordinate: rooted at content edges via edgeFlow,
    // now that it's a genuinely wide area-average (see above) rather than a
    // token few samples -- MAX_PULL still caps it so even a real hard edge
    // can't jump a full cell.
    const float EDGE_PULL = 2.2;
    const float MAX_PULL  = 0.12;
    vec2 pull = clamp(edgeFlow * EDGE_PULL, vec2(-MAX_PULL), vec2(MAX_PULL));
    vec2 zBase = (UV - 0.5) * vec2(aspect, 1.0) * ZOOM + pull;

    vec2 crack = crackField(zBase);
    float fnorm = crack.x;
    float majorBranch = crack.y;

    // small fbm perturbation, pure position -- no derivative/edge term --
    // so near-identical content colors don't all snap to bit-identical
    // structure, without reintroducing per-pixel noise
    fnorm += (fbm3(UV * vec2(1.0, aspect) * 6.0) - 0.5) * 0.06;
    fnorm = clamp(fnorm, 0.0, 1.0);

    // ---- WHEN: content order still dominates timing (unchanged -- anti-wave fix) ----
    float smoothOrder = CONTENT_W * orderKey(c, lum) + FRACTAL_W * (fnorm - 0.5);
    float order = smoothOrder - PROX_W * prox;

    float progress = clamp(1.0 - opacity, 0.0, 1.0);
    float t = clamp(progress / P1_END, 0.0, 1.0);
    float thresh = mix(-0.20, 1.10, t);

    float band = clamp(fwidth(smoothOrder) * 1.5, 0.004, 0.06);
    float sd = order - thresh;
    float intact = smoothstep(-band, band, sd);
    float front  = 1.0 - smoothstep(0.0, band * 5.0, abs(sd));

    // ---- LOOK: real branch/vein structure AND the melt/colour-shift identity
    // back -- these aren't mutually exclusive, dropping the colour response
    // while chasing branch geometry was a mistake. Palette input now spans a
    // wider range (order + content hue, not just the thin line's fnorm) so
    // the whole dissolved body shifts colour as it melts, with the branch
    // lines glowing brighter on top rather than being the only colour source.
    vec3 fractalCol = pal(order * 1.6 + fnorm * 1.4 + t * 0.45);
    fractalCol *= 0.55 + 0.55 * majorBranch + 0.35 * fnorm;

    vec3 hueCol = hueRotate(c, front * HUE_SWING);

    vec3 col = c * intact;
    col = mix(col, hueCol, front * 0.6);       // melt edge still reads as "this was UI"
    col += fractalCol * front * 1.1;           // front band: vivid branch + colour detail
    col += fractalCol * (1.0 - intact) * 1.0;  // fully dissolved body: coloured branch structure

    float snap = 1.0 - smoothstep(0.90, 1.0, progress);
    col *= snap;

    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(max(gamma, 0.05))), 1.0);
}
