#version 450
// Averages a wide patch of the frame into a tiny picture. Blended over time so the
// glow drifts instead of flashing along with the game.
layout(location = 0) in vec2 vPos;
layout(location = 0) out vec4 fragColor;
layout(set = 0, binding = 0) uniform sampler2D uTexture;

void main() {
    vec3 sum = vec3(0.0);
    for (int y = -2; y <= 2; ++y) {
        for (int x = -2; x <= 2; ++x) {
            sum += texture(uTexture, clamp(vPos + vec2(float(x), float(y)) * 0.06, 0.01, 0.99)).rgb;
        }
    }
    fragColor = vec4(sum / 25.0, 0.15);
}
