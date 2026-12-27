#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;

uniform mat4 uMvpMatrix;
uniform mat4 uModelMatrix;
uniform vec3 uSunDir;

// Unit direction on the local (unrotated) Earth sphere: no UV seam at +-180 deg, no polar pinch.
out vec3 vLocalDir;
// Sun direction in the same local frame (used for volumetric self-shadowing).
out vec3 vLocalSunDir;
out vec3 vWorldPos;
out vec3 vWorldNormal;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    mat3 modelRot = mat3(uModelMatrix);
    vec4 worldPos = uModelMatrix * vec4(aPosition, 1.0);
    vLocalDir = safeNormalize(aPosition);
    vLocalSunDir = safeNormalize(transpose(modelRot) * uSunDir);
    vWorldPos = worldPos.xyz;
    vWorldNormal = safeNormalize(modelRot * aNormal);
    gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
}
