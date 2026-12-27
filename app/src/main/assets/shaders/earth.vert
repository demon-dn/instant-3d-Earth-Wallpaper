#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in vec3 aTangent;

uniform mat4 uMvpMatrix;
uniform mat4 uModelMatrix;

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec3 vWorldTangent;
out vec2 vUv;
out vec3 vLocalPos;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec4 worldPos = uModelMatrix * vec4(aPosition, 1.0);
    mat3 normalMat = mat3(uModelMatrix);
    vWorldPos = worldPos.xyz;
    vWorldNormal = safeNormalize(normalMat * aNormal);
    vWorldTangent = safeNormalize(normalMat * aTangent);
    vUv = aUv;
    vLocalPos = aPosition;
    gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
}
