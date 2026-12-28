#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in vec3 aTangent;

uniform mat4 uMvpMatrix;
uniform mat4 uModelMatrix;
uniform sampler2D uNormDispTex;
uniform float uBaseDispScale;
uniform float uOlympusDispBoost;

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec3 vWorldTangent;
out vec2 vUv;
out float vOlympusMask;
out float vElevation;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    // Explicit LOD required in vertex shaders across Android 13-16 Mali/PowerVR/Adreno GLES 3.0 drivers.
    vec4 normDisp = textureLod(uNormDispTex, aUv, 2.0);
    float disp = (normDisp.b - 0.27) * uBaseDispScale + normDisp.b * normDisp.a * uOlympusDispBoost;
    vec3 displacedLocalPos = aPosition + aNormal * disp;

    vec4 worldPos = uModelMatrix * vec4(displacedLocalPos, 1.0);
    mat3 normalMat = mat3(uModelMatrix);

    vWorldPos = worldPos.xyz;
    vWorldNormal = safeNormalize(normalMat * aNormal);
    vWorldTangent = safeNormalize(normalMat * aTangent);
    vUv = aUv;
    vOlympusMask = normDisp.a;
    vElevation = normDisp.b;

    gl_Position = uMvpMatrix * vec4(displacedLocalPos, 1.0);
}
