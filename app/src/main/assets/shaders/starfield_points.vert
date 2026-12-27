#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec3 aEqPos;
layout(location = 1) in float aVmag;
layout(location = 2) in float aBvIndex;
layout(location = 3) in vec3 aExplicitColor;

uniform mat4 uSkyViewProjMatrix;
uniform mat4 uSkyModelMatrix;
uniform float uPixelScale;
uniform float uTimeSec;
uniform float uTwinkleAmount;
uniform float uPointScaleBoost;
uniform float uHorizonFade;
uniform int uBloomEnabled;
uniform int uUseExplicitColor;
uniform int uIsMoonDisc;

out vec3 vColor;
out float vEnergy;
out float vProminence;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

// Piecewise spectral B-V color index -> O / B / A / F / G / K / M stellar chromaticity
vec3 bvToSpectralRgb(float bvRaw) {
    float bv = clamp(bvRaw, -0.40, 2.00);
    vec3 classO = vec3(0.60, 0.75, 1.00); // -0.35 O / early B (hot electric blue)
    vec3 classA = vec3(0.85, 0.91, 1.00); //  0.00 B9 / A0 (Sirius / Vega blue-white)
    vec3 classF = vec3(0.99, 0.98, 0.95); //  0.35 F5 (Procyon pure warm-white)
    vec3 classG = vec3(1.00, 0.93, 0.79); //  0.65 G2 (Solar golden-white)
    vec3 classK = vec3(1.00, 0.76, 0.50); //  1.15 K2 (Arcturus amber-orange)
    vec3 classM = vec3(1.00, 0.56, 0.34); //  1.75 M2 (Betelgeuse / Antares ruby-orange)

    if (bv < 0.0) {
        return mix(classO, classA, clamp((bv + 0.35) / 0.35, 0.0, 1.0));
    }
    if (bv < 0.35) {
        return mix(classA, classF, clamp(bv / 0.35, 0.0, 1.0));
    }
    if (bv < 0.65) {
        return mix(classF, classG, clamp((bv - 0.35) / 0.30, 0.0, 1.0));
    }
    if (bv < 1.15) {
        return mix(classG, classK, clamp((bv - 0.65) / 0.50, 0.0, 1.0));
    }
    return mix(classK, classM, clamp((bv - 1.15) / 0.65, 0.0, 1.0));
}

void main() {
    vec3 unitDir = safeNormalize(aEqPos);
    vec4 skyWorld = uSkyModelMatrix * vec4(unitDir, 1.0);
    gl_Position = uSkyViewProjMatrix * vec4(unitDir, 1.0);

    float horizonAtten = mix(
        1.0,
        mix(0.22, 1.0, smoothstep(-0.26, 0.05, skyWorld.y)),
        clamp(uHorizonFade, 0.0, 1.0)
    );

    float pxScale = max(uPixelScale, 0.5);

    if (uIsMoonDisc == 1) {
        vColor = vec3(0.96, 0.95, 0.92);
        vEnergy = horizonAtten;
        vProminence = 1.0;
        float moonExpand = (uBloomEnabled == 1) ? 1.45 : 1.05;
        gl_PointSize = clamp(24.0 * pxScale * moonExpand, 10.0, 72.0);
        return;
    }

    vec3 baseColor = (uUseExplicitColor == 1)
        ? clamp(aExplicitColor, vec3(0.0), vec3(1.5))
        : bvToSpectralRgb(aBvIndex);

    float safeMag = clamp(aVmag, -4.6, 10.5);
    // Pogson astronomical flux ratio: 10^(-0.4 * (m - m_ref))
    float pogsonExp = clamp(-0.4 * (safeMag - 1.75), -3.4, 2.2);
    float pogsonFlux = pow(10.0, pogsonExp);
    float perceptual = clamp(0.038 + 0.92 * pow(max(pogsonFlux, 1e-5), 0.54), 0.032, 3.8);

    float phase = dot(unitDir, vec3(19.17, 31.41, 47.23));
    float freq = 1.05 + 1.65 * fract(abs(phase));
    float twinkle = 1.0 - clamp(uTwinkleAmount, 0.0, 0.35) * (0.5 - 0.5 * sin(uTimeSec * freq + phase));

    float prominence = smoothstep(2.8, -1.3, safeMag);
    float baseDiameter = mix(1.30, 7.40, smoothstep(8.5, -1.6, safeMag))
        * pxScale
        * max(uPointScaleBoost, 0.5);
    float bloomExpand = (uBloomEnabled == 1) ? mix(1.0, 2.25, prominence) : 1.0;

    vColor = baseColor;
    vEnergy = perceptual * twinkle * horizonAtten;
    vProminence = prominence;
    gl_PointSize = clamp(baseDiameter * bloomExpand, 1.15, 54.0);
}
