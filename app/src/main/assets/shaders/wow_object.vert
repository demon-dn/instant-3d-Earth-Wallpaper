#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec2 aQuadCorner;

uniform mat4 uSkyViewProjMatrix;
uniform vec3 uCenterEq;
uniform vec3 uCamRightEq;
uniform vec3 uCamUpEq;
uniform vec2 uParallaxShift;
uniform float uAngularRadius;
uniform float uRotationRad;

out vec2 vLocalUv;
out vec2 vRotatedUv;

void main() {
    float c = cos(uRotationRad);
    float s = sin(uRotationRad);

    vLocalUv = aQuadCorner;
    vRotatedUv = vec2(
        aQuadCorner.x * c - aQuadCorner.y * s,
        aQuadCorner.x * s + aQuadCorner.y * c
    );

    vec3 offsetRight = uCamRightEq * (aQuadCorner.x * uAngularRadius + uParallaxShift.x);
    vec3 offsetUp = uCamUpEq * (aQuadCorner.y * uAngularRadius + uParallaxShift.y);
    vec3 worldEq = uCenterEq + offsetRight + offsetUp;

    gl_Position = uSkyViewProjMatrix * vec4(worldEq, 1.0);
}
