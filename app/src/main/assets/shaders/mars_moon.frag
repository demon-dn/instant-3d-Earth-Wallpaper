#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vLocalDir;

uniform vec3 uSunDir;
uniform vec3 uCameraPos;
uniform vec3 uBaseColor;
uniform float uCraterStrength;
uniform float uRoughness;

out vec4 fragColor;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

// PCG3D integer hash (Jarzynski & Olano 2020). No sin-hash: consistent across all mobile GPUs.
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

float valueNoise3(vec3 p) {
    vec3 cell = floor(p);
    ivec3 i = ivec3(cell);
    vec3 f = p - cell;
    vec3 u = f * f * (3.0 - 2.0 * f);

    float n000 = hash33(i).x;
    float n100 = hash33(i + ivec3(1, 0, 0)).x;
    float n010 = hash33(i + ivec3(0, 1, 0)).x;
    float n110 = hash33(i + ivec3(1, 1, 0)).x;
    float n001 = hash33(i + ivec3(0, 0, 1)).x;
    float n101 = hash33(i + ivec3(1, 0, 1)).x;
    float n011 = hash33(i + ivec3(0, 1, 1)).x;
    float n111 = hash33(i + ivec3(1, 1, 1)).x;

    return mix(
        mix(mix(n000, n100, u.x), mix(n010, n110, u.x), u.y),
        mix(mix(n001, n101, u.x), mix(n011, n111, u.x), u.y),
        u.z
    );
}

// Cellular crater field in 3D asteroid space (returns height offset & rim mask).
vec2 craterField(vec3 p) {
    ivec3 baseCell = ivec3(floor(p));
    vec3 f = fract(p);
    float bestHeight = 0.0;
    float bestRim = 0.0;

    for (int z = -1; z <= 1; ++z) {
        for (int y = -1; y <= 1; ++y) {
            for (int x = -1; x <= 1; ++x) {
                ivec3 c = baseCell + ivec3(x, y, z);
                vec3 rnd = hash33(c);
                vec3 center = vec3(float(x), float(y), float(z)) + 0.18 + 0.64 * rnd;
                float radius = 0.18 + 0.28 * rnd.z;
                float d = length(f - center) / max(radius, 0.05);
                if (d < 1.35) {
                    float bowl = smoothstep(0.0, 0.92, d);
                    float pit = (1.0 - bowl) * -0.45;
                    float rim = exp(-pow((d - 0.96) / 0.18, 2.0)) * 0.22;
                    bestHeight += pit + rim;
                    bestRim = max(bestRim, rim);
                }
            }
        }
    }
    return vec2(bestHeight, bestRim);
}

float regolithHeight(vec3 dir) {
    float n1 = valueNoise3(dir * 5.2);
    float n2 = valueNoise3(dir * 13.7 + vec3(2.3, -1.7, 4.1));
    vec2 c1 = craterField(dir * 3.8 + vec3(1.1, 2.7, -0.9));
    return (n1 * 0.55 + n2 * 0.25 + c1.x * uCraterStrength);
}

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);
    vec3 dir = safeNormalize(vLocalDir);

    // Finite-difference micro-normal perturbation in local 3D space.
    float eps = 0.035;
    float h0 = regolithHeight(dir);
    float hx = regolithHeight(safeNormalize(dir + vec3(eps, 0.0, 0.0)));
    float hy = regolithHeight(safeNormalize(dir + vec3(0.0, eps, 0.0)));
    float hz = regolithHeight(safeNormalize(dir + vec3(0.0, 0.0, eps)));
    vec3 grad = (vec3(hx, hy, hz) - h0) / eps;
    vec3 perturbedN = safeNormalize(N - grad * (0.24 * uCraterStrength));

    // Lommel-Seeliger-inspired dusty regolith reflectance with crisp airless terminator.
    float ndl = dot(perturbedN, L);
    float geomNdl = dot(N, L);
    float ndv = max(dot(perturbedN, V), 0.04);
    float shadowTerm = smoothstep(-0.08, 0.16, geomNdl);
    float lambert = max(ndl, 0.0);
    float lommel = lambert / max(lambert + ndv * (0.6 + 0.5 * uRoughness), 0.18);
    float irradiance = shadowTerm * mix(lambert, lommel * 1.15, 0.62);

    float albedoVar = 0.78 + 0.40 * valueNoise3(dir * 7.5 + vec3(-3.1, 1.4, 2.8));
    vec2 cr = craterField(dir * 3.8 + vec3(1.1, 2.7, -0.9));
    float rimDust = 1.0 + cr.y * 0.45 * uCraterStrength;
    vec3 albedo = uBaseColor * albedoVar * rimDust;

    // Tiny warm dust-bounce from Mars on the night side so the silhouette barely reads without losing OLED black.
    vec3 faintAmbient = uBaseColor * vec3(0.035, 0.022, 0.016) * (1.0 - shadowTerm);
    // Warm dusty Fresnel rim so the lumpy silhouette reads against Mars' night side.
    float rim = pow(1.0 - clamp(dot(N, V), 0.0, 1.0), 2.4);
    vec3 rimGlow = uBaseColor * vec3(1.25, 1.08, 0.94) * (rim * 0.14);
    vec3 color = albedo * (irradiance * 1.38) + faintAmbient + rimGlow;

    fragColor = vec4(color, 1.0);
}
