#version 300 es
precision highp float;

in vec3 vLocalDir;
in vec3 vLocalSunDir;
in vec3 vWorldPos;
in vec3 vWorldNormal;

uniform vec3 uSunDir;
uniform vec3 uCameraPos;
uniform float uCloudDriftRad;
uniform float uMorphTime;
uniform float uCloudCoverage;
uniform int uOctaves;

out vec4 fragColor;

// Field contrast so that mean cloud density ~= uCloudCoverage (calibrated offline on 2e5 sphere samples).
const float FBM_GAIN = 2.2;
const float PI = 3.14159265;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

// ---- Shared cloud noise block: keep byte-identical with earth.frag (shadows must match 1:1) ----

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

// ---- End of shared cloud noise block ----

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);

    int octaves = clamp(uOctaves, 1, 6);
    int warpOct = max(2, octaves - 2);

    vec3 p = cloudDriftRotate(vLocalDir, uCloudDriftRad);
    vec3 q = cloudWarp(p, uMorphTime, warpOct);
    float density = coverageDensity(cloudField(p, q, octaves), uCloudCoverage);

    // Volumetric self-shadowing: one cheap step toward the Sun reusing the warp vector.
    vec3 sunStepDir = safeNormalize(safeNormalize(vLocalDir) + safeNormalize(vLocalSunDir) * 0.035);
    vec3 pSun = cloudDriftRotate(sunStepDir, uCloudDriftRad);
    float sunDensity = coverageDensity(cloudField(pSun, q, warpOct), uCloudCoverage);
    float selfShadow = mix(1.0, 0.55, sunDensity * smoothstep(0.0, 0.45, density));

    float NdotL = dot(N, L);
    float dayIllum = smoothstep(-0.12, 0.24, NdotL);
    float terminatorRim = smoothstep(-0.18, -0.02, NdotL) * (1.0 - smoothstep(0.02, 0.22, NdotL));

    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float limbFade = smoothstep(0.03, 0.22, ndv);

    vec3 dayCloudColor = vec3(0.97, 0.98, 1.00) * (0.28 + 0.72 * clamp(NdotL + 0.12, 0.0, 1.0)) * selfShadow;
    vec3 sunsetRimColor = vec3(1.00, 0.50, 0.22);
    vec3 nightCloudColor = vec3(0.025, 0.038, 0.068);

    vec3 litCloud = mix(nightCloudColor, dayCloudColor, dayIllum);
    litCloud += sunsetRimColor * (terminatorRim * 0.45);

    float nightAlphaFade = mix(0.32, 0.92, smoothstep(-0.34, 0.08, NdotL));
    float alpha = clamp(density * nightAlphaFade * limbFade, 0.0, 1.0);

    fragColor = vec4(litCloud, alpha);
}
