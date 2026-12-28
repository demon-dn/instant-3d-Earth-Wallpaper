#version 300 es
precision highp float;
precision highp int;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec4 vColorMat;

uniform vec3 uSunDir;
uniform vec3 uCameraPos;
uniform vec3 uEarthCenterWorld;
uniform float uSunlitFactor;
uniform vec3 uRimColor;

out vec4 fragColor;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    if (!gl_FrontFacing) {
        N = -N;
    }
    vec3 V = safeNormalize(uCameraPos - vWorldPos);
    vec3 L = safeNormalize(uSunDir);
    vec3 H = safeNormalize(L + V);
    vec3 nadirDir = safeNormalize(uEarthCenterWorld - vWorldPos);

    vec3 baseColor = clamp(vColorMat.rgb, 0.0, 1.0);
    float matType = clamp(vColorMat.a, 0.0, 1.0);
    float sunlit = clamp(uSunlitFactor, 0.0, 1.0);

    // Direct solar Lambert illumination (+ subtle back-scatter on thin solar wings)
    float ndl = max(dot(N, L), 0.0);
    float solarBackscatter = (matType > 0.75) ? max(dot(-N, L), 0.0) * 0.18 : 0.0;
    float lambert = (ndl + solarBackscatter) * sunlit;

    // Bluish earthshine reflected from Earth's sunlit hemisphere below the station
    float dayEarthBelow = smoothstep(-0.20, 0.45, dot(-nadirDir, L));
    float facingEarth = 0.5 + 0.5 * dot(N, nadirDir);
    vec3 earthshine = vec3(0.28, 0.52, 0.88) * (0.06 + 0.19 * dayEarthBelow) * facingEarth;

    // Metallic specular for dark-blue solar arrays (a > 0.75) and radiators / copper masts
    vec3 specular = vec3(0.0);
    if (matType > 0.75) {
        float specSolar = pow(max(dot(N, H), 1e-5), 28.0) * 0.65 * sunlit;
        vec3 nadirHalf = safeNormalize(nadirDir + V);
        float earthGlint = pow(max(dot(N, nadirHalf), 1e-5), 12.0) * 0.14 * (0.30 + 0.70 * dayEarthBelow);
        specular = vec3(0.76, 0.89, 1.00) * specSolar + vec3(0.35, 0.60, 0.95) * earthGlint;
    } else if (matType > 0.35) {
        float specMetal = pow(max(dot(N, H), 1e-5), 18.0) * 0.38 * sunlit;
        specular = mix(baseColor, vec3(1.0), 0.55) * specMetal;
    }

    // Always-active signature Fresnel rim light + contour emissive, boosted on Earth's night side
    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float rim = pow(max(1.0 - ndv, 1e-5), 2.2);
    float rimStrength = mix(0.58, 0.36, sunlit);
    float contourEmissive = mix(0.065, 0.030, sunlit);

    vec3 ambient = baseColor * mix(0.16, 0.12, sunlit);
    vec3 lit = ambient + baseColor * (lambert * 0.92 + earthshine) + specular;
    vec3 color = lit + clamp(uRimColor, 0.0, 1.0) * (rim * rimStrength + contourEmissive);

    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
