#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec2 vUv;

// GL_R8 equirectangular rasters, bound by SatelliteCloudLayer.prepareShadowBinding (units 4 / 5).
uniform sampler2D uCloudTexPrev;
uniform sampler2D uCloudTexCurr;
uniform float uCloudCrossfadeAlpha;
uniform float uCloudCoverage;
uniform float uCloudDriftRad;
uniform vec3 uSunDir;
uniform vec3 uCameraPos;

out vec4 fragColor;

const float INV_TAU = 0.159154943;
const float PI = 3.14159265;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

// ---- Shared satellite block: keep identical with earth.frag ----

// Variant A wind drift: latitude factor (0.85 + 0.30 * cos(lat)) applied as a periodic sin(drift)
// differential so the shift stays continuous when uCloudDriftRad wraps at 2*PI (GL_REPEAT on S).
vec2 satelliteCloudUv(vec2 uv, float driftRad) {
    float latFactor = 0.85 + 0.30 * cos((uv.y - 0.5) * PI);
    float shiftX = -INV_TAU * (driftRad + (latFactor - 1.0) * sin(driftRad));
    return vec2(uv.x + shiftX, clamp(uv.y, 0.001, 0.999));
}

float satelliteDensity(float rawCloud, float coverage) {
    float c = clamp(coverage, 0.0, 1.0);
    float shaped = pow(max(rawCloud, 1e-4), mix(1.65, 0.55, c));
    return smoothstep(0.08, 0.86, shaped);
}

// ---- End of shared satellite block ----

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);

    vec2 cloudUv = satelliteCloudUv(vUv, uCloudDriftRad);
    float rawCloud = mix(
        texture(uCloudTexPrev, cloudUv).r,
        texture(uCloudTexCurr, cloudUv).r,
        clamp(uCloudCrossfadeAlpha, 0.0, 1.0)
    );
    float density = satelliteDensity(rawCloud, uCloudCoverage);

    float NdotL = dot(N, L);
    float dayIllum = smoothstep(-0.12, 0.24, NdotL);
    float terminatorRim = smoothstep(-0.18, -0.02, NdotL) * (1.0 - smoothstep(0.02, 0.22, NdotL));

    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float limbFade = smoothstep(0.03, 0.22, ndv);

    // Thick satellite clouds read slightly darker at their core (cheap thickness cue, no extra fetch).
    float thickness = mix(1.0, 0.80, smoothstep(0.55, 1.0, rawCloud));
    vec3 dayCloudColor = vec3(0.97, 0.98, 1.00) * (0.28 + 0.72 * clamp(NdotL + 0.12, 0.0, 1.0)) * thickness;
    vec3 sunsetRimColor = vec3(1.00, 0.50, 0.22);
    vec3 nightCloudColor = vec3(0.025, 0.038, 0.068);

    vec3 litCloud = mix(nightCloudColor, dayCloudColor, dayIllum);
    litCloud += sunsetRimColor * (terminatorRim * 0.45);

    float nightAlphaFade = mix(0.32, 0.92, smoothstep(-0.34, 0.08, NdotL));
    float alpha = clamp(density * nightAlphaFade * limbFade, 0.0, 1.0);

    fragColor = vec4(litCloud, alpha);
}
