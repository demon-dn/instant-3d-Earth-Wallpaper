#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec3 aPosition;
layout(location = 2) in vec2 aUv;

uniform mat4 uSkyViewProjMatrix;
uniform mat4 uSkyModelMatrix;

out vec2 vUv;
out float vHorizonY;

void main() {
    vec4 skyWorld = uSkyModelMatrix * vec4(aPosition, 1.0);
    vUv = aUv;
    vHorizonY = skyWorld.y;
    gl_Position = uSkyViewProjMatrix * vec4(aPosition, 1.0);
}
