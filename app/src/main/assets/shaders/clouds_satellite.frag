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
uniform int uCloudDynamicsEnabled;
uniform int uCloudStormsEnabled;
uniform float uCloudFlowPhase;
uniform int uLightningCount;
uniform vec4 uLightningPosRadius[8];
uniform vec4 uLightningIntensity[8];

out vec4 fragColor;

const float INV_TAU = 0.159154943;
const float PI = 3.14159265;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

// ---- Shared discrete lightning block: keep byte-identical across earth/clouds shaders ----

float discreteLightningGlow(vec3 worldDir, int useCloudChannel) {
    if (uLightningCount <= 0) return 0.0;
    float glow = 0.0;
    for (int i = 0; i < 8; ++i) {
        if (i >= uLightningCount) break;
        vec4 inten = uLightningIntensity[i];
        float chan = (useCloudChannel != 0) ? inten.y : inten.z;
        float amp = inten.x * chan;
        if (amp <= 0.001) continue;
        vec4 pr = uLightningPosRadius[i];
        vec3 diff = worldDir - pr.xyz;
        float d2 = dot(diff, diff);
        float r = max(pr.w, 0.01);
        float r2 = r * r;
        if (d2 > r2 * 9.0) continue;
        glow += amp * exp(-d2 / r2);
    }
    return min(glow, 1.35);
}

// ---- End of shared discrete lightning block ----

float sampleSatRaw(vec2 uv) {
    float curr = texture(uCloudTexCurr, uv).r;
    if (uCloudCrossfadeAlpha >= 0.999) return curr;
    float prev = texture(uCloudTexPrev, uv).r;
    return mix(prev, curr, clamp(uCloudCrossfadeAlpha, 0.0, 1.0));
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

vec3 uvToSphereDir(vec2 uv) {
    float phi = PI * clamp(uv.y, 0.001, 0.999);
    float lambda = (uv.x - 0.5) * 6.2831853;
    float sinPhi = sin(phi);
    return vec3(sinPhi * sin(lambda), cos(phi), sinPhi * cos(lambda));
}

vec2 planetaryWindField(vec2 uv) {
    float lat = (0.5 - uv.y) * PI;
    float lon = uv.x * 6.2831853;
    float polarMask = sin(clamp(uv.y, 0.001, 0.999) * PI);
    float zonal = -0.55 * cos(lat * 3.0) * polarMask;
    float eddyU = 0.35 * sin(lon * 4.0 + lat * 3.0) * cos(lat * 2.0);
    float eddyV = 0.28 * cos(lon * 4.0 - lat * 2.0) * polarMask;
    return vec2(zonal + eddyU, eddyV) * 0.018;
}

float sampleSatelliteAdvectedRaw(vec2 baseUv) {
    if (uCloudDynamicsEnabled == 0) return sampleSatRaw(baseUv);
    vec2 flow = planetaryWindField(baseUv);
    float p0 = fract(uCloudFlowPhase);
    float p1 = fract(uCloudFlowPhase + 0.5);
    float w = abs(2.0 * p0 - 1.0);
    vec2 uv0 = vec2(baseUv.x - flow.x * (p0 - 0.5), clamp(baseUv.y - flow.y * (p0 - 0.5), 0.001, 0.999));
    vec2 uv1 = vec2(baseUv.x - flow.x * (p1 - 0.5), clamp(baseUv.y - flow.y * (p1 - 0.5), 0.001, 0.999));
    return mix(sampleSatRaw(uv0), sampleSatRaw(uv1), w);
}

// ---- End of shared satellite block ----

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);

    vec2 cloudUv = satelliteCloudUv(vUv, uCloudDriftRad);
    float rawCloud = sampleSatelliteAdvectedRaw(cloudUv);
    float density = satelliteDensity(rawCloud, uCloudCoverage);

    float NdotL = dot(N, L);
    float dayIllum = smoothstep(-0.12, 0.24, NdotL);
    float terminatorRim = smoothstep(-0.18, -0.02, NdotL) * (1.0 - smoothstep(0.02, 0.22, NdotL));

    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float limbFade = smoothstep(0.03, 0.22, ndv);

    // Thick satellite clouds read slightly darker at their core (cheap thickness cue, no extra fetch).
    float thickness = mix(1.0, 0.80, smoothstep(0.55, 1.0, rawCloud));
    vec3 baseDayAlbedo = vec3(0.97, 0.98, 1.00);
    vec3 sunsetRimColor = vec3(1.00, 0.50, 0.22);
    float rimStrength = 0.45;
    float anvilShadow = 1.0;

    if (uCloudStormsEnabled == 1) {
        vec3 cDir = uvToSphereDir(cloudUv);
        float stormLatMask = 1.0 - smoothstep(0.72, 0.92, abs(cDir.y));
        float stormCore = density * smoothstep(0.74, 0.96, rawCloud) * stormLatMask;
        baseDayAlbedo = mix(baseDayAlbedo, vec3(0.58, 0.66, 0.79), stormCore * 0.44);
        sunsetRimColor = mix(sunsetRimColor, vec3(0.92, 0.42, 0.52), stormCore * 0.45);
        rimStrength = mix(0.45, 0.56, stormCore);
        if (NdotL > -0.16 && stormCore > 0.01) {
            vec3 rawT = vec3(N.z, 0.0, -N.x);
            float tLen = sqrt(max(dot(rawT, rawT), 1e-8));
            vec3 T = rawT / tLen;
            vec3 B = safeNormalize(cross(N, T));
            float polarFade = smoothstep(0.02, 0.12, tLen);
            vec2 sunStepUv = vec2(dot(L, T), -dot(L, B)) * (0.0045 * polarFade);
            float rawSun = sampleSatRaw(vec2(cloudUv.x + sunStepUv.x, clamp(cloudUv.y + sunStepUv.y, 0.001, 0.999)));
            anvilShadow = mix(1.0, 0.76, smoothstep(0.35, 0.90, rawSun) * stormCore);
        }
    }

    vec3 dayCloudColor = baseDayAlbedo * (0.28 + 0.72 * clamp(NdotL + 0.12, 0.0, 1.0)) * thickness * anvilShadow;
    vec3 nightCloudColor = vec3(0.025, 0.038, 0.068);

    vec3 litCloud = mix(nightCloudColor, dayCloudColor, dayIllum);
    litCloud += sunsetRimColor * (terminatorRim * rimStrength);

    float nightAlphaFade = mix(0.32, 0.92, smoothstep(-0.34, 0.08, NdotL));
    float alpha = clamp(density * nightAlphaFade * limbFade, 0.0, 1.0);

    if (uLightningCount > 0 && NdotL < 0.06 && density > 0.14) {
        float nightGate = 1.0 - smoothstep(-0.16, 0.06, NdotL);
        float cloudGlow = discreteLightningGlow(N, 1) * nightGate * smoothstep(0.14, 0.78, density);
        litCloud += vec3(0.60, 0.78, 1.00) * (cloudGlow * 0.92);
        alpha = clamp(max(alpha, cloudGlow * 0.55 * limbFade), 0.0, 1.0);
    }

    fragColor = vec4(litCloud, alpha);
}
