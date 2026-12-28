#version 450
// The game's picture. The same as in gl_renderer.cpp, though without the filters so far.
layout(location = 0) in vec2 vPos;
layout(location = 0) out vec4 fragColor;
layout(set = 0, binding = 0) uniform sampler2D uTexture;
layout(push_constant) uniform Look {
    vec2 texSize;
    int smoothly;
} look;

// Hard pixel edges of even width, however the picture is scaled. Needs linear filtering.
vec3 sharp(vec2 p) {
    vec2 t = p * look.texSize;
    vec2 seam = floor(t + 0.5);
    t = seam + clamp((t - seam) / min(fwidth(t), vec2(1.0)), -0.5, 0.5);
    return texture(uTexture, t / look.texSize).rgb;
}

void main() {
    fragColor = vec4(look.smoothly == 1 ? texture(uTexture, vPos).rgb : sharp(vPos), 1.0);
}
