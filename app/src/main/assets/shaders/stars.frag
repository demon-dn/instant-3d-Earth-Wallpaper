#version 300 es
precision highp float;

in vec2 vNdc;

uniform vec2 uResolution;
uniform vec2 uParallaxOffset;
uniform float uTimeSec;

out vec4 fragColor;

vec2 hash22(ivec2 cell) {
    uvec2 q = uvec2(cell + ivec2(32768));
    q = q * 1664525u + 1013904223u;
    q.x += q.y * 1664525u;
    q.y += q.x * 1664525u;
    q ^= (q >> 16u);
    q.x += q.y * 1664525u;
    q.y += q.x * 1664525u;
    q ^= (q >> 16u);
    return vec2(q) * (1.0 / 4294967295.0);
}

vec3 starTint(float seed) {
    vec3 coolBlue = vec3(0.74, 0.86, 1.00);
    vec3 pureWhite = vec3(0.98, 0.98, 1.00);
    vec3 warmGold = vec3(1.00, 0.85, 0.68);
    if (seed < 0.45) {
        return mix(coolBlue, pureWhite, clamp(seed / 0.45, 0.0, 1.0));
    }
    return mix(pureWhite, warmGold, clamp((seed - 0.45) / 0.55, 0.0, 1.0));
}

vec3 evalStarLayer(vec2 baseUv, float gridScale, float densityThreshold, float parallaxWeight, float pixelRadius) {
    vec2 shifted = baseUv - uParallaxOffset * parallaxWeight;
    vec2 gridPos = shifted * gridScale;
    ivec2 cell = ivec2(floor(gridPos));
    vec2 local = fract(gridPos);

    vec2 rndA = hash22(cell);
    if (rndA.x < densityThreshold) {
        return vec3(0.0);
    }

    vec2 rndB = hash22(cell + ivec2(191, 733));
    vec2 starCenter = vec2(0.18) + rndB * 0.64;
    float dist = length(local - starCenter);

    float normPresence = clamp((rndA.x - densityThreshold) / max(1.0 - densityThreshold, 1e-4), 0.0, 1.0);
    float mag = pow(max(normPresence, 1e-4), 3.4);

    float coreRadius = max(pixelRadius * gridScale * mix(0.75, 1.45, mag), 0.012);
    float core = 1.0 - smoothstep(0.0, coreRadius, dist);
    float halo = (1.0 - smoothstep(0.0, coreRadius * 2.8, dist)) * 0.28 * mag;

    float twinkleFreq = 0.7 + 1.9 * rndA.y;
    float twinklePhase = rndB.x * 6.2831853;
    float twinkle = 0.86 + 0.14 * sin(uTimeSec * twinkleFreq + twinklePhase);

    float intensity = (core * core + halo) * (0.22 + 0.88 * mag) * twinkle;
    return starTint(rndA.y) * intensity;
}

void main() {
    vec2 safeRes = max(uResolution, vec2(1.0));
    float minDim = max(min(safeRes.x, safeRes.y), 1.0);
    vec2 uv = (vNdc * 0.5) * (safeRes / minDim);
    float pixelSize = 1.0 / minDim;

    float radialBg = clamp(length(uv) * 0.85, 0.0, 1.0);
    vec3 bg = mix(vec3(0.014, 0.024, 0.052), vec3(0.004, 0.007, 0.018), radialBg);

    vec3 stars = vec3(0.0);
    stars += evalStarLayer(uv + vec2(3.17, 1.41), 24.0, 0.925, 0.036, pixelSize * 1.35);
    stars += evalStarLayer(uv + vec2(11.3, 7.89), 52.0, 0.905, 0.022, pixelSize * 1.15) * 0.82;
    stars += evalStarLayer(uv + vec2(23.7, 19.2), 104.0, 0.885, 0.011, pixelSize * 1.00) * 0.52;

    fragColor = vec4(bg + stars, 1.0);
}
