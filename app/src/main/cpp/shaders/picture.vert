#version 450
// A rectangle that fills the viewport, without any vertex data.
layout(location = 0) out vec2 vPos; // 0..1 from the top left

void main() {
    vPos = vec2(gl_VertexIndex & 1, gl_VertexIndex >> 1);
    gl_Position = vec4(vPos * 2.0 - 1.0, 0.0, 1.0);
}
