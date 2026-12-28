#version 450
// The tiny picture from glow_sample.frag, spread softly over the whole surface.
layout(location = 0) in vec2 vPos;
layout(location = 0) out vec4 fragColor;
layout(set = 0, binding = 0) uniform sampler2D uTexture;

void main() {
    vec2 size = vec2(textureSize(uTexture, 0));
    vec2 st = vPos * size - 0.5;
    vec2 f = fract(st);
    vec2 uv = (floor(st) + f * f * (3.0 - 2.0 * f) + 0.5) / size;
    float noise = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    fragColor = vec4(texture(uTexture, uv).rgb * 0.55 + (noise - 0.5) / 128.0, 1.0);
}
