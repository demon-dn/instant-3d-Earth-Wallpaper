#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec2 aQuadCorner;

uniform mat4 uViewProjMatrix;
uniform vec3 uWorldPos;
uniform vec2 uHalfSizeNdc;

out vec2 vQuad;

void main() {
    vec4 clip = uViewProjMatrix * vec4(uWorldPos, 1.0);
    if (clip.w <= 0.001) {
        vQuad = vec2(2.0);
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    // Preserve hardware depth of the surface-offset world anchor so Mars & moons occlude markers.
    vec2 ndcOffset = aQuadCorner * uHalfSizeNdc;
    vQuad = aQuadCorner;
    gl_Position = vec4(clip.xy + ndcOffset * clip.w, clip.z, clip.w);
}
