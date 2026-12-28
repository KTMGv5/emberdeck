#version 450
// The game's picture, with the same filters as in gl_renderer.cpp. Change both together.
layout(location = 0) in vec2 vPos;
layout(location = 0) out vec4 fragColor;
layout(set = 0, binding = 0) uniform sampler2D uTexture;
layout(push_constant) uniform Look {
    vec2 texSize;
    vec2 native; // the picture in the console's own pixels
    vec2 cells;  // cells and lines of the filters: those pixels, or groups of them if they are too small to see
    int mode;
} look;

// Gaps between LCD cells
float lcdGrid(vec2 p, float strength) {
    vec2 cell = p * look.cells;
    vec2 px = fwidth(cell);
    vec2 f = abs(fract(cell) - 0.5) * 2.0;
    vec2 edge = smoothstep(1.0 - px * 2.0, vec2(1.0), f);
    float fade = 1.0 - smoothstep(0.4, 0.6, max(px.x, px.y));
    return 1.0 - strength * fade * max(edge.x, edge.y);
}

// Hard pixel edges of even width, however the picture is scaled. Needs linear filtering.
vec3 sharp(vec2 p) {
    vec2 t = p * look.texSize;
    vec2 seam = floor(t + 0.5);
    t = seam + clamp((t - seam) / min(fwidth(t), vec2(1.0)), -0.5, 0.5);
    return texture(uTexture, t / look.texSize).rgb;
}

// 3D drawn finer than on the console: blend over one of the console's own pixels
vec3 soft(vec2 p) {
    vec2 d = 0.25 / look.native;
    return 0.25 * (texture(uTexture, p + d).rgb + texture(uTexture, p - d).rgb +
                   texture(uTexture, p + vec2(d.x, -d.y)).rgb + texture(uTexture, p + vec2(-d.x, d.y)).rgb);
}

void main() {
    vec2 p = vPos;
    vec3 color;
    if (look.mode == 3) {
        // CRT: curved glass, scanlines, aperture grille, vignette
        vec2 c = p * 2.0 - 1.0;
        c *= 1.0 + c.yx * c.yx * vec2(0.022, 0.034);
        p = c * 0.5 + 0.5;
        if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) discard;
        color = texture(uTexture, p).rgb;
        color *= color;
        float lines = min(look.cells.y, 240.0);
        float wave = 0.5 - 0.5 * cos(p.y * lines * 6.2831853);
        float luma = dot(color, vec3(0.299, 0.587, 0.114));
        color *= mix(mix(0.45, 0.8, luma), 1.15, wave);
        int m = int(mod(gl_FragCoord.x, 3.0));
        color *= vec3(m == 0 ? 1.12 : 0.88, m == 1 ? 1.12 : 0.88, m == 2 ? 1.12 : 0.88);
        color = sqrt(color * 1.25);
        vec2 v = p * (1.0 - p);
        color *= clamp(pow(v.x * v.y * 40.0, 0.18), 0.0, 1.0);
    } else if (look.mode >= 4) {
        color = sharp(p);
        if (look.mode == 5) {
            // Original Game Boy: four shades of green
            float l = floor(dot(color, vec3(0.299, 0.587, 0.114)) * 3.0 + 0.5);
            color = l < 0.5 ? vec3(0.06, 0.22, 0.06)
                  : l < 1.5 ? vec3(0.19, 0.38, 0.19)
                  : l < 2.5 ? vec3(0.55, 0.67, 0.06)
                            : vec3(0.61, 0.74, 0.06);
        }
        color *= lcdGrid(p, 0.35);
    } else if (look.mode == 2) {
        color = sharp(p);
        float wave = 0.5 - 0.5 * cos(p.y * look.cells.y * 6.2831853);
        color *= mix(0.55, 1.12, wave);
    } else if (look.mode == 1) {
        color = look.native.y < look.texSize.y ? soft(p) : texture(uTexture, p).rgb;
    } else {
        color = sharp(p);
    }
    fragColor = vec4(color, 1.0);
}
