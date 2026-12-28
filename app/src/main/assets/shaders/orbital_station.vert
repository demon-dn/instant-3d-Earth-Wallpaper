#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColorMat;

uniform mat4 uMvpMatrix;
uniform mat4 uModelMatrix;

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec4 vColorMat;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec4 worldPos = uModelMatrix * vec4(aPosition, 1.0);
    vWorldPos = worldPos.xyz;
    vWorldNormal = safeNormalize(mat3(uModelMatrix) * aNormal);
    vColorMat = aColorMat;
    gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
}
