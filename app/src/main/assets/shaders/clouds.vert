#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;

uniform mat4 uMvpMatrix;
uniform mat4 uModelMatrix;
uniform float uCloudDriftRad;

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec2 vCloudUv;

const float INV_TAU = 0.159154943;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec4 worldPos = uModelMatrix * vec4(aPosition, 1.0);
    vWorldPos = worldPos.xyz;
    vWorldNormal = safeNormalize(mat3(uModelMatrix) * aNormal);
    vCloudUv = vec2(aUv.x - uCloudDriftRad * INV_TAU, aUv.y);
    gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
}
