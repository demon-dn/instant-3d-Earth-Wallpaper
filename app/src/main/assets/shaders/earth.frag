#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vWorldTangent;
in vec2 vUv;
in vec3 vLocalPos;

uniform sampler2D uDayTex;
uniform sampler2D uNightTex;
uniform sampler2D uNormSpecTex;
uniform mat4 uModelMatrix;
uniform vec3 uSunDir;
uniform vec3 uCameraPos;

// Rev 0002 cloud block (names = EarthCloudUniforms in CloudLayerContract.kt).
uniform int uCloudShaderMode;        // 0 = off, 1 = procedural 3D FBM, 2 = satellite GL_R8
uniform float uCloudCoverage;
uniform float uCloudMorphTime;
uniform int uCloudOctaves;
uniform sampler2D uSatCloudPrevTex;  // unit 4
uniform sampler2D uSatCloudCurrTex;  // unit 5
uniform float uCloudCrossfadeAlpha;
uniform int uCloudShadowEnabled;
uniform float uCloudDriftRad;
uniform int uCloudDynamicsEnabled;
uniform float uCloudFlowPhase;
uniform int uLightningCount;
uniform vec4 uLightningPosRadius[8];
uniform vec4 uLightningIntensity[8];

out vec4 fragColor;

const float INV_TAU = 0.159154943;
const float PI = 3.14159265;
const float FBM_GAIN = 2.2;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

// ---- Shared cloud noise block: keep byte-identical with clouds_procedural.frag ----

// PCG3D integer hash (Jarzynski & Olano 2020). No sin-hash: exact on every mobile GPU.
uvec3 pcg3d(uvec3 v) {
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    return v;
}

vec3 hash33(ivec3 p) {
    return vec3(pcg3d(uvec3(p)) >> 8u) * (1.0 / 16777215.0);
}

float gradNoise3(vec3 p) {
    vec3 cell = floor(p);
    ivec3 i = ivec3(cell);
    vec3 f = p - cell;
    vec3 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    float n000 = dot(hash33(i) * 2.0 - 1.0, f);
    float n100 = dot(hash33(i + ivec3(1, 0, 0)) * 2.0 - 1.0, f - vec3(1.0, 0.0, 0.0));
    float n010 = dot(hash33(i + ivec3(0, 1, 0)) * 2.0 - 1.0, f - vec3(0.0, 1.0, 0.0));
    float n110 = dot(hash33(i + ivec3(1, 1, 0)) * 2.0 - 1.0, f - vec3(1.0, 1.0, 0.0));
    float n001 = dot(hash33(i + ivec3(0, 0, 1)) * 2.0 - 1.0, f - vec3(0.0, 0.0, 1.0));
    float n101 = dot(hash33(i + ivec3(1, 0, 1)) * 2.0 - 1.0, f - vec3(1.0, 0.0, 1.0));
    float n011 = dot(hash33(i + ivec3(0, 1, 1)) * 2.0 - 1.0, f - vec3(0.0, 1.0, 1.0));
    float n111 = dot(hash33(i + ivec3(1, 1, 1)) * 2.0 - 1.0, f - vec3(1.0, 1.0, 1.0));
    return mix(
        mix(mix(n000, n100, u.x), mix(n010, n110, u.x), u.y),
        mix(mix(n001, n101, u.x), mix(n011, n111, u.x), u.y),
        u.z
    );
}

float fbm3(vec3 p, int octaves) {
    float sum = 0.0;
    float amp = 0.5;
    float norm = 0.0;
    for (int k = 0; k < 6; ++k) {
        if (k >= octaves) break;
        sum += amp * gradNoise3(p);
        norm += amp;
        p = p * 2.03 + vec3(1.7, -3.1, 2.3);
        amp *= 0.5;
    }
    return clamp(0.5 + FBM_GAIN * sum / max(norm, 1e-4), 0.0, 1.0);
}

// Rotate around Y by -drift plus a zonal shear. The shear uses sin(drift) so it stays continuous
// when the CPU wraps uCloudDriftRad at 2*PI (a linear `shear * drift` term would jump every wrap).
vec3 cloudDriftRotate(vec3 dir, float driftRad) {
    vec3 p = safeNormalize(dir);
    float zonalShear = 0.22 * cos(p.y * PI) * sin(driftRad);
    float a = -driftRad + zonalShear;
    float c = cos(a);
    float s = sin(a);
    return vec3(p.x * c + p.z * s, p.y, -p.x * s + p.z * c);
}

vec3 cloudWarp(vec3 p, float morphTime, int warpOct) {
    vec3 wp = p * 2.35;
    return vec3(
        fbm3(wp + vec3(0.0, morphTime, 0.0), warpOct),
        fbm3(wp + vec3(4.1, -morphTime * 0.8, 1.7), warpOct),
        fbm3(wp + vec3(-2.3, 3.1, morphTime * 0.6), warpOct)
    );
}

float cloudField(vec3 p, vec3 q, int octaves) {
    return fbm3(p * 3.6 + 1.15 * (q - 0.5), octaves);
}

float coverageDensity(float field, float coverage) {
    float threshold = 1.0 - clamp(coverage, 0.10, 0.92);
    return smoothstep(threshold - 0.18, threshold + 0.26, field);
}

vec3 applyProceduralSwirl(vec3 p, float morphTime) {
    if (uCloudDynamicsEnabled == 0) return p;
    float polarMask = sqrt(max(1.0 - p.y * p.y, 0.0));
    float wave = sin(p.x * 5.0 + morphTime * 1.4) * cos(p.z * 5.0 - morphTime * 1.1);
    float ang = 0.14 * wave * polarMask;
    float c = cos(ang);
    float s = sin(ang);
    return vec3(p.x * c + p.z * s, p.y, -p.x * s + p.z * c);
}

// ---- End of shared cloud noise block ----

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
    float curr = texture(uSatCloudCurrTex, uv).r;
    if (uCloudCrossfadeAlpha >= 0.999) return curr;
    float prev = texture(uSatCloudPrevTex, uv).r;
    return mix(prev, curr, clamp(uCloudCrossfadeAlpha, 0.0, 1.0));
}

// ---- Shared satellite block: keep identical with clouds_satellite.frag ----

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

// Domain-warp vector of the procedural clouds above `localDir` (shared by overhead + shadow samples).
vec3 cloudWarpAt(vec3 localDir) {
    if (uCloudShaderMode != 1) return vec3(0.5);
    int warpOct = max(2, clamp(uCloudOctaves, 1, 6) - 2);
    vec3 p = applyProceduralSwirl(cloudDriftRotate(localDir, uCloudDriftRad), uCloudMorphTime);
    return cloudWarp(p, uCloudMorphTime, warpOct);
}

// Cloud density above a surface point. Mode 1 uses the same warp as clouds_procedural.frag and the
// first 3 FBM octaves (the low-frequency body of every cloud); mode 2 uses the R8 cross-fade.
float sampleCloudDensityAt(vec3 localDir, vec2 uv, vec3 warpQ) {
    if (uCloudShaderMode == 1) {
        int fieldOct = clamp(uCloudOctaves, 1, 3);
        vec3 p = applyProceduralSwirl(cloudDriftRotate(localDir, uCloudDriftRad), uCloudMorphTime);
        return coverageDensity(cloudField(p, warpQ, fieldOct), uCloudCoverage);
    }
    if (uCloudShaderMode == 2) {
        vec2 cloudUv = satelliteCloudUv(uv, uCloudDriftRad);
        float rawCloud = sampleSatelliteAdvectedRaw(cloudUv);
        return satelliteDensity(rawCloud, uCloudCoverage);
    }
    return 0.0;
}

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 T = safeNormalize(vWorldTangent - N * dot(vWorldTangent, N));
    vec3 B = safeNormalize(cross(N, T));
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);

    vec3 dayAlbedo = texture(uDayTex, vUv).rgb;
    vec3 nightLights = texture(uNightTex, vUv).rgb;
    vec4 normSpec = texture(uNormSpecTex, vUv);
    float oceanMask = clamp(normSpec.b, 0.0, 1.0);

    float geomNdotL = dot(N, L);
    float terminatorReliefBoost = 1.0 - smoothstep(0.0, 0.42, abs(geomNdotL));
    float bumpStrength = mix(0.32, 0.92, terminatorReliefBoost) * (1.0 - 0.85 * oceanMask);
    vec2 normalXY = (normSpec.rg * 2.0 - 1.0) * bumpStrength;
    vec3 perturbedN = safeNormalize(N + T * normalXY.x + B * normalXY.y);

    float NdotL = dot(perturbedN, L);
    float dayTerm = smoothstep(-0.14, 0.18, NdotL);
    float sunIrradiance = dayTerm * mix(0.24, 1.0, clamp(NdotL, 0.0, 1.0));

    vec3 localDir = safeNormalize(vLocalPos);
    vec3 warpQ = (uCloudShaderMode == 1 && (geomNdotL < 0.08 || (uCloudShadowEnabled == 1 && geomNdotL > -0.18)))
        ? cloudWarpAt(localDir)
        : vec3(0.5);
    float overheadCloud = (uCloudShaderMode != 0 && geomNdotL < 0.08)
        ? sampleCloudDensityAt(localDir, vUv, warpQ)
        : 0.0;

    float cloudShadow = 1.0;
    if (uCloudShaderMode != 0 && uCloudShadowEnabled == 1 && geomNdotL > -0.18) {
        float lowSunStretch = clamp(1.0 / max(geomNdotL + 0.25, 0.22), 1.0, 3.0);
        float shadowCloud;
        if (uCloudShaderMode == 1) {
            // 3D step toward the Sun in the local Earth frame: no polar distortion.
            vec3 localSunDir = safeNormalize(transpose(mat3(uModelMatrix)) * L);
            vec3 shadowDir = safeNormalize(localDir + localSunDir * (0.018 * lowSunStretch));
            shadowCloud = sampleCloudDensityAt(shadowDir, vUv, warpQ);
        } else {
            vec2 sunTangentShift = vec2(dot(L, T), -dot(L, B)) * (0.0028 * lowSunStretch);
            vec2 shadowUv = vec2(vUv.x + sunTangentShift.x, clamp(vUv.y + sunTangentShift.y, 0.001, 0.999));
            float rawShadow = sampleSatRaw(satelliteCloudUv(shadowUv, uCloudDriftRad));
            shadowCloud = satelliteDensity(rawShadow, uCloudCoverage);
        }
        cloudShadow = 1.0 - 0.52 * shadowCloud;
    }

    float twilightBand = smoothstep(-0.16, -0.01, geomNdotL) * (1.0 - smoothstep(0.01, 0.22, geomNdotL));
    vec3 twilightTint = vec3(0.96, 0.38, 0.12);

    vec3 dayColor = dayAlbedo * sunIrradiance * cloudShadow;
    dayColor += dayAlbedo * twilightTint * (twilightBand * 0.38 * cloudShadow);

    vec3 H = safeNormalize(L + V);
    float NdotH = clamp(dot(perturbedN, H), 1e-4, 1.0);
    float tightGlint = pow(NdotH, 72.0) * 0.58;
    float broadSheen = pow(NdotH, 18.0) * 0.16;
    vec3 specTint = mix(vec3(0.94, 0.97, 1.00), vec3(1.00, 0.62, 0.30), twilightBand);
    vec3 oceanSpecular = specTint * ((tightGlint + broadSheen) * oceanMask * dayTerm * cloudShadow);

    float nightMask = 1.0 - smoothstep(-0.16, 0.05, geomNdotL);
    float cityOcclusion = 1.0 - 0.78 * overheadCloud;
    vec3 cityGlow = nightLights * vec3(1.12, 0.95, 0.76) * (1.32 * nightMask * cityOcclusion);
    vec3 nightAmbient = dayAlbedo * vec3(0.008, 0.013, 0.024) * nightMask;

    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float limbFresnel = pow(max(1.0 - ndv, 1e-4), 3.4);
    vec3 limbPalette = mix(vec3(0.24, 0.58, 1.00), vec3(0.94, 0.44, 0.16), twilightBand);
    float limbVis = mix(0.06, 0.46, smoothstep(-0.22, 0.25, geomNdotL));
    vec3 surfaceHaze = limbPalette * (limbFresnel * limbVis);

    vec3 oceanLightning = vec3(0.0);
    if (uCloudShaderMode != 0 && uLightningCount > 0 && geomNdotL < 0.06 && oceanMask > 0.05) {
        float nightGate = 1.0 - smoothstep(-0.16, 0.06, geomNdotL);
        float oceanFlash = discreteLightningGlow(N, 0) * nightGate;
        oceanLightning = vec3(0.55, 0.78, 1.00) * (oceanFlash * oceanMask * 0.34);
    }

    vec3 color = dayColor + oceanSpecular + cityGlow + nightAmbient + surfaceHaze + oceanLightning;
    fragColor = vec4(color, 1.0);
}
