#version 300 es
precision highp float;

layout(location = 0) in vec2 aQuadCorner;

uniform mat4 uViewProjMatrix;
uniform vec3 uWorldPos;
uniform vec3 uCameraPos;
uniform float uHalfSizeWorld;

out vec2 vUV;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec3 toCam = safeNormalize(uCameraPos - uWorldPos);
    // Lift slightly toward camera to avoid z-fighting against the r=1.012 cloud shell
    // while keeping hardware depth occlusion behind Earth (r=1.0) and the Moon.
    vec3 anchorWorld = uWorldPos + toCam * 0.008;
    vec3 worldUp = (abs(toCam.y) < 0.96) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 right = safeNormalize(cross(worldUp, toCam));
    vec3 up = cross(toCam, right);
    vec3 worldVertex = anchorWorld + (right * aQuadCorner.x + up * aQuadCorner.y) * uHalfSizeWorld;
    vUV = aQuadCorner * 0.5 + 0.5;
    gl_Position = uViewProjMatrix * vec4(worldVertex, 1.0);
}
