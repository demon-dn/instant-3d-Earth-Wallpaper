#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec2 aQuadCorner;

uniform mat4 uViewProjMatrix;
uniform vec3 uWorldPos;
uniform vec3 uCameraPos;
uniform vec2 uHalfSizeNdc;

out vec2 vQuad;

const float CAMERA_RAY_OFFSET = 0.008;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    // Small shift toward the camera prevents flat halo edges from clipping into the r=1.012 cloud shell
    // while keeping exact hardware depth occlusion behind solid Earth (r=1.0) and the Moon.
    vec3 toCamDir = safeNormalize(uCameraPos - uWorldPos);
    vec3 anchorWorld = uWorldPos + toCamDir * CAMERA_RAY_OFFSET;

    vec4 clip = uViewProjMatrix * vec4(anchorWorld, 1.0);
    if (clip.w <= 0.001) {
        vQuad = vec2(2.0);
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    vec2 ndcOffset = aQuadCorner * uHalfSizeNdc;
    vQuad = aQuadCorner;
    gl_Position = vec4(clip.xy + ndcOffset * clip.w, clip.z, clip.w);
}
