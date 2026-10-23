#extension GL_OES_EGL_image_external : require
#extension GL_OES_standard_derivatives : enable

precision highp float;

uniform samplerExternalOES texUnit;   // the screen content (screenshot)
uniform float opacity;                // 1.0 (on) -> 0.0 (off)
uniform float gamma;                  // display shaping
varying vec2 UV;

const float TAU = 6.28318531;

// ---- timing split: content dominates, fractal only shapes the front ----
// CONTENT_W + FRACTAL_W must not drift order outside the thresh sweep below.
const float CONTENT_W = 0.88;
const float FRACTAL_W = 0.12;
const float PROX_W    = 0.10;
const float P1_END    = 0.90;
const float HUE_SWING = 1.60;

// ---------- hash / value noise / fbm / ridged (kept from the WIP) ----------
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

float ridged(vec2 p){
    float sum = 0.0, amp = 0.55, w = 1.0;
    for (int i = 0; i < 4; i++){
        float n = 1.0 - abs(vnoise(p)*2.0 - 1.0);
        n *= n;
        sum += n * amp * w;
        w = clamp(n*1.8, 0.0, 1.0);
        p = p*2.11 + 7.9;
        amp *= 0.5;
    }
    return clamp(sum, 0.0, 1.0);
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

// ---------- the content order key (lifted straight from purepixel) ----------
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

void main(){
    vec2 texel = fwidth(UV);
    float aspect = texel.x / max(texel.y, 1e-9);   // H/W, keeps offsets pixel-equal
    vec2 aspInv = vec2(1.0, 1.0/aspect);

    vec3 c = clamp(texture2D(texUnit, UV).rgb, 0.0, 1.0);
    float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));

    // content edge flow (gradient), so filaments bend along real screen lines
    vec2 cg = vec2(dFdx(lum), dFdy(lum));

    // proximity to real content detail (WIP's halo, reads folded together)
    float RAD = 0.030;
    float a0 = hash(UV / max(texel, vec2(1e-6))) * TAU;
    float acc = 0.0, wsum = 0.0;
    for (int i = 0; i < 8; i++){
        float fi = (float(i) + 0.5) / 8.0;
        float ang = a0 + float(i) * 2.39996;
        vec2 off = vec2(cos(ang), sin(ang)) * (RAD * sqrt(fi)) * aspInv;
        float w = 1.0 - 0.85 * fi;
        acc += w * abs(dot(texture2D(texUnit, UV + off).rgb, vec3(0.2126, 0.7152, 0.0722)) - lum);
        wsum += w;
    }
    float prox = pow(clamp(acc / wsum * 8.0, 0.0, 1.0), 0.65);

    // fractal field, domain-warped by content value AND edge flow
    vec2 warp = vec2(lum, c.r - c.b) * 2.0 + cg * 3.0;
    vec2 p = UV * vec2(1.0, aspect) * 3.0 + warp;

    vec2 q  = vec2(fbm3(p), fbm3(p + vec2(5.2, 1.3)));
    vec2 w2 = vec2(fbm3(p + 3.0*q + vec2(1.7, 9.2)),
                   fbm3(p + 3.0*q + vec2(8.3, 2.8)));
    vec2 pw = p + 2.4 * w2;
    float vein = ridged(pw * 1.6);

    // ---- WHEN (smooth parts only; prox excluded from the band to avoid dither) ----
    float smoothOrder = CONTENT_W * orderKey(c, lum) + FRACTAL_W * (vein - 0.5);
    float order = smoothOrder - PROX_W * prox;

    float progress = clamp(1.0 - opacity, 0.0, 1.0);
    float t = clamp(progress / P1_END, 0.0, 1.0);
    float thresh = mix(-0.20, 1.10, t);   // order lives ~[-0.16, 0.94]

    float band = clamp(fwidth(smoothOrder) * 1.5, 0.004, 0.06);
    float sd = order - thresh;
    float intact = smoothstep(-band, band, sd);
    float front  = 1.0 - smoothstep(0.0, band * 5.0, abs(sd));

    // ---- LOOK: content fading out, fractal colour + hue-rotated edge at front ----
    vec3 hueCol = hueRotate(c, front * HUE_SWING);
    vec3 tint = pal(fract(vein * 1.9 + order * 0.5 + t * 0.4));

    vec3 col = c * intact;
    col = mix(col, hueCol, front);
    col += tint * front * 0.9;
    col += tint * (1.0 - intact) * 0.8;

    float snap = 1.0 - smoothstep(0.90, 1.0, progress);
    col *= snap;

    gl_FragColor = vec4(pow(clamp(col, 0.0, 1.0), vec3(max(gamma, 0.05))), 1.0);
}
