#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec2 aQuadCorner;

uniform mat4 uSkyViewProjMatrix;
uniform mat4 uSkyModelMatrix;
uniform vec3 uPlanetEqPos;
uniform vec2 uHalfSizeNdc;
uniform float uHorizonFade;

out vec2 vLocalUv;
out float vHorizonAtten;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec3 unitDir = safeNormalize(uPlanetEqPos);
    vec4 clip = uSkyViewProjMatrix * vec4(unitDir, 1.0);
    if (clip.w <= 0.001) {
        vLocalUv = vec2(2.0);
        vHorizonAtten = 0.0;
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    vec4 skyWorld = uSkyModelMatrix * vec4(unitDir, 1.0);
    vHorizonAtten = mix(
        1.0,
        mix(0.22, 1.0, smoothstep(-0.26, 0.05, skyWorld.y)),
        clamp(uHorizonFade, 0.0, 1.0)
    );

    vec2 ndcCenter = clip.xy / max(clip.w, 1e-4);
    vec2 cornerNdc = ndcCenter + aQuadCorner * uHalfSizeNdc;

    vLocalUv = aQuadCorner;
    gl_Position = vec4(cornerNdc, 0.0, 1.0);
}
