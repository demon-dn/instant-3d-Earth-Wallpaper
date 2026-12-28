#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vWorldTangent;
in vec2 vUv;
in float vOlympusMask;
in float vElevation;

uniform sampler2D uAlbedoTex;
uniform sampler2D uNormDispTex;
uniform vec3 uSunDir;
uniform vec3 uCameraPos;
uniform int uOlympusHighlight;

out vec4 fragColor;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 T = safeNormalize(vWorldTangent - N * dot(vWorldTangent, N));
    vec3 B = safeNormalize(cross(N, T));
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);

    vec3 albedo = texture(uAlbedoTex, vUv).rgb;
    vec4 normDisp = texture(uNormDispTex, vUv);
    float olympusMask = clamp(max(normDisp.a, vOlympusMask * 0.65), 0.0, 1.0);

    float geomNdotL = dot(N, L);
    float terminatorBoost = 1.0 - smoothstep(0.0, 0.48, abs(geomNdotL));

    // Base rocky Martian relief; amplify tangent-space normals up to 12.0x inside Olympus Mons mask.
    float baseBump = mix(1.05, 2.35, terminatorBoost);
    float olympusGain = (uOlympusHighlight == 1)
        ? mix(1.0, 12.0, olympusMask * mix(0.65, 1.0, terminatorBoost))
        : 1.0;
    vec2 normalXY = (normDisp.rg * 2.0 - 1.0) * (baseBump * olympusGain);
    vec3 perturbedN = safeNormalize(N + T * normalXY.x + B * normalXY.y);

    float NdotL = dot(perturbedN, L);
    float dayTerm = smoothstep(-0.15, 0.20, NdotL);
    float diffuse = dayTerm * mix(0.18, 1.0, clamp(NdotL, 0.0, 1.0));

    // Soft Martian twilight band; no city lights and no ocean specular.
    float twilightBand = smoothstep(-0.18, -0.01, geomNdotL) * (1.0 - smoothstep(0.01, 0.24, geomNdotL));
    vec3 twilightTint = vec3(0.95, 0.42, 0.18);

    // Subtle matte mineral scatter (Oren-Nayar-like grazing lift on dusty plains).
    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float dustGrazing = pow(max(1.0 - ndv, 1e-4), 1.8) * 0.10 * dayTerm;
    vec3 litSurface = albedo * (diffuse + dustGrazing);
    litSurface += albedo * twilightTint * (twilightBand * 0.42);

    // Dedicated warm golden-dust rim light on Olympus Mons flanks when highlight is active.
    vec3 olympusRim = vec3(0.0);
    if (uOlympusHighlight == 1 && olympusMask > 0.02) {
        float slopeNdv = clamp(dot(perturbedN, V), 0.0, 1.0);
        float rimFresnel = pow(max(1.0 - slopeNdv, 1e-4), 2.2);
        float sunOblique = smoothstep(-0.12, 0.35, geomNdotL) * (1.0 - 0.35 * clamp(geomNdotL, 0.0, 1.0));
        vec3 dustGold = vec3(1.00, 0.64, 0.32);
        olympusRim = dustGold * (olympusMask * rimFresnel * sunOblique * 0.85);
    }

    // Thin daytime CO2 dust haze at the limb, fading to exact #000000 OLED on the night side.
    float limbFresnel = pow(max(1.0 - ndv, 1e-4), 3.6);
    float co2DayVis = smoothstep(-0.18, 0.28, geomNdotL);
    vec3 co2Palette = mix(vec3(0.86, 0.47, 0.27), twilightTint, twilightBand);
    vec3 co2Haze = co2Palette * (limbFresnel * co2DayVis * 0.44);

    vec3 color = litSurface + olympusRim + co2Haze;
    fragColor = vec4(color, 1.0);
}
