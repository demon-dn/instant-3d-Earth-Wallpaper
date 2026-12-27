#version 300 es
precision highp float;
precision highp int;

in vec2 vLocalUv;
in vec2 vRotatedUv;

uniform int uKind;
uniform vec3 uTintColor;
uniform float uSeed;
uniform vec2 uLayerParallax;
uniform float uOpacity;

out vec4 fragColor;

float hash12(ivec2 cell) {
    uvec2 q = uvec2(cell + ivec2(16384));
    q = q * 1664525u + 1013904223u;
    q.x += q.y * 1664525u;
    q.y += q.x * 1664525u;
    q ^= (q >> 16u);
    return float(q.x ^ q.y) * (1.0 / 4294967295.0);
}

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

float valueNoise(vec2 p) {
    ivec2 i = ivec2(floor(p));
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);

    float a = hash12(i);
    float b = hash12(i + ivec2(1, 0));
    float c = hash12(i + ivec2(0, 1));
    float d = hash12(i + ivec2(1, 1));

    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(vec2 p) {
    float sum = 0.0;
    float amp = 0.52;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int idx = 0; idx < 4; idx++) {
        sum += amp * valueNoise(p);
        p = rot * p * 2.03 + vec2(7.13, 3.71);
        amp *= 0.50;
    }
    return sum;
}

// Kind 0: Spiral / Magellanic Galaxy (M31 Andromeda, M51 Whirlpool, LMC, SMC)
vec3 renderGalaxy(vec2 uv, vec3 tint, float seed, vec2 parallax) {
    float inclination = mix(1.45, 2.55, fract(seed * 1.37));
    vec2 disc = vec2(uv.x, uv.y * inclination);
    float r = length(disc);
    if (r >= 1.25) {
        return vec3(0.0);
    }

    vec2 outerDisc = vec2((uv.x - parallax.x * 0.35), (uv.y - parallax.y * 0.35) * inclination);
    float rOuter = max(length(outerDisc), 0.015);
    float theta = atan(outerDisc.y, abs(outerDisc.x) < 1e-5 ? 1e-5 : outerDisc.x);

    float spiralPhase = 2.0 * theta - 4.4 * log(rOuter) + seed * 6.2831853;
    float armWave = 0.5 + 0.5 * cos(spiralPhase);
    float noiseDetail = fbm(outerDisc * 4.6 + vec2(seed * 13.0, seed * 7.0));
    float dustLane = smoothstep(0.32, 0.72, fbm(outerDisc * 7.5 - vec2(seed * 5.0)));

    float coreGlow = exp(-r * 6.2) * 1.15 + exp(-r * 2.4) * 0.36;
    float discEnv = exp(-rOuter * 2.65) * (1.0 - smoothstep(0.75, 1.18, rOuter));
    float arms = pow(max(armWave, 1e-4), 1.8) * (0.48 + 0.85 * noiseDetail) * discEnv;
    float absorption = 1.0 - 0.38 * dustLane * smoothstep(0.08, 0.45, rOuter);

    vec3 warmCore = vec3(1.00, 0.91, 0.74) * coreGlow;
    vec3 coolArms = mix(tint, vec3(0.68, 0.82, 1.00), 0.35) * (arms * 0.92);
    vec3 hiiKnots = vec3(0.95, 0.48, 0.68) * (pow(max(armWave * noiseDetail, 1e-4), 3.2) * discEnv * 0.45);
    return (warmCore + coolArms + hiiKnots) * absorption;
}

// Kind 1: Emission Nebula (M42 Orion, M8 Lagoon, NGC 7000)
vec3 renderNebula(vec2 uv, vec3 tint, float seed, vec2 parallax) {
    vec2 pCore = uv * 2.6 + vec2(seed * 11.3, seed * 5.7);
    vec2 pVeil = (uv - parallax * 0.45) * 3.4 + vec2(seed * 4.1, seed * 17.9);

    vec2 warp = vec2(fbm(pCore + vec2(1.7, 9.2)), fbm(pCore + vec2(8.3, 2.8)));
    float gasA = fbm(pCore + warp * 1.45);
    float gasB = fbm(pVeil - warp * 1.15);

    float rad = length(uv);
    float cavity = smoothstep(0.04, 0.24, length(uv - vec2(0.04, -0.03)));
    float envelope = exp(-rad * 1.95) * (1.0 - smoothstep(0.58, 0.96, rad));

    float coreMask = exp(-rad * 4.2) * (0.55 + 0.75 * gasA);
    float wingMask = pow(max(gasB, 1e-4), 1.45) * envelope * (0.55 + 0.45 * cavity);
    float darkDust = smoothstep(0.42, 0.78, fbm(pVeil * 1.9 + vec2(3.3)));

    vec3 oiiiTeal = vec3(0.36, 0.88, 0.96) * (coreMask * 0.95);
    vec3 hAlphaWings = mix(tint, vec3(0.96, 0.34, 0.56), 0.45) * (wingMask * 1.10);

    // Ionizing Trapezium star cluster at center
    float trapDist = length(uv - parallax * 0.15);
    float trapezium = exp(-trapDist * trapDist * 190.0) * 0.85;

    return (oiiiTeal + hAlphaWings) * (1.0 - 0.36 * darkDust) + vec3(0.92, 0.96, 1.00) * trapezium;
}

// Kind 2: Open / Globular Cluster (M45 Pleiades, M13 Hercules)
vec3 renderCluster(vec2 uv, vec3 tint, float seed, vec2 parallax) {
    float rad = length(uv);
    float isGlobular = step(0.88, tint.r) * (1.0 - step(0.88, tint.b));

    // Reflection wispy veil (Pleiades) or unresolved stellar halo (M13)
    float veilNoise = fbm((uv - parallax * 0.30) * 3.8 + vec2(seed * 9.1, 2.4));
    float haloProfile = mix(
        exp(-rad * 2.5) * (0.35 + 0.85 * veilNoise) * 0.42,
        exp(-rad * 4.6) * 0.95 + exp(-rad * 2.1) * 0.25,
        isGlobular
    );
    vec3 accum = tint * haloProfile * (1.0 - smoothstep(0.62, 0.96, rad));

    int baseSeed = int(floor(seed * 97.0));
    for (int i = 0; i < 10; i++) {
        vec2 rnd = hash22(ivec2(baseSeed + i * 13, i * 29 + 7));
        float spread = mix(0.52, 0.30, isGlobular);
        vec2 starPos = (rnd * 2.0 - 1.0) * spread + parallax * (0.12 + 0.03 * float(i));
        vec2 d = uv - starPos;
        float d2 = dot(d, d);
        float weight = mix(0.35, 1.0, fract(rnd.x * 7.13));
        float core = exp(-d2 * 320.0) * weight;
        float spikes = (exp(-abs(d.x) * 44.0) + exp(-abs(d.y) * 44.0))
            * exp(-sqrt(max(d2, 0.0)) * 9.5)
            * 0.16
            * weight
            * (1.0 - 0.65 * isGlobular);
        vec3 starCol = mix(tint, vec3(1.0, 0.97, 0.90), float(i % 3) * 0.22);
        accum += starCol * (core + spikes);
    }
    return accum;
}

void main() {
    float radial = length(vLocalUv);
    float edgeFade = 1.0 - smoothstep(0.60, 0.98, radial);
    if (edgeFade <= 0.002 || uOpacity <= 0.002) {
        discard;
    }

    vec3 color;
    if (uKind == 0) {
        color = renderGalaxy(vRotatedUv, uTintColor, uSeed, uLayerParallax);
    } else if (uKind == 1) {
        color = renderNebula(vRotatedUv, uTintColor, uSeed, uLayerParallax);
    } else {
        color = renderCluster(vRotatedUv, uTintColor, uSeed, uLayerParallax);
    }

    vec3 finalGlow = max(color, vec3(0.0)) * (edgeFade * clamp(uOpacity, 0.0, 1.5));
    fragColor = vec4(finalGlow, 1.0);
}
