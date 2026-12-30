#version 300 es
precision highp float;
precision highp int;

in vec2 vUV;

uniform float uTime;
uniform float uStrokePhase;
uniform float uIntensity;
uniform float uSeed;
uniform float uAspect;
uniform float uAngleRad;
uniform float uBranching;
uniform float uNightLimbMask;

out vec4 fragColor;

const float HALF_PI = 1.57079633;

// PCG3D integer hash (Jarzynski & Olano 2020). No sin-hash: deterministic across mobile GPUs.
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

vec3 hash3u(uvec3 v) {
    return vec3(pcg3d(v) >> 8u) * (1.0 / 16777215.0);
}

float sdSegment(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a;
    vec2 ba = b - a;
    float h = clamp(dot(pa, ba) / max(dot(ba, ba), 1e-6), 0.0, 1.0);
    return length(pa - ba * h);
}

float evalProceduralBranches(vec2 p, float seed) {
    uint seedBits = uint(clamp(seed, 0.0, 1.0) * 65535.0) + 17u;
    float rad = length(p);
    float accum = 0.0;

    // 3 deterministic articulated branches from the core (2 main + 1 shorter fork), 2 SDF segments each.
    for (int i = 0; i < 3; ++i) {
        uint bi = uint(i);
        vec3 rA = hash3u(uvec3(seedBits, bi * 31u + 7u, 101u));
        vec3 rB = hash3u(uvec3(seedBits * 13u + 3u, bi * 59u + 19u, 211u));

        float baseAng;
        float branchLen;
        float branchAmp;
        if (i == 0) {
            baseAng = HALF_PI + (rA.x - 0.5) * 1.05;
            branchLen = mix(0.24, 0.38, rA.y);
            branchAmp = 0.55;
        } else if (i == 1) {
            baseAng = -HALF_PI + (rA.x - 0.5) * 1.15;
            branchLen = mix(0.22, 0.36, rA.y);
            branchAmp = 0.52;
        } else {
            float side = (rB.z > 0.5) ? 1.0 : -1.0;
            baseAng = side * mix(0.20, 2.35, rA.x);
            branchLen = mix(0.18, 0.27, rA.y);
            branchAmp = 0.40;
        }

        vec2 dir1 = vec2(cos(baseAng), sin(baseAng));
        vec2 perp1 = vec2(-dir1.y, dir1.x);
        float midFrac = mix(0.42, 0.62, rA.z);
        float kink = (rB.x - 0.5) * 0.11;
        vec2 mid = dir1 * (branchLen * midFrac) + perp1 * kink;

        float tipAng = baseAng + (rB.y - 0.5) * 0.85;
        vec2 tip = mid + vec2(cos(tipAng), sin(tipAng)) * (branchLen * (1.0 - midFrac));

        float tRad = clamp(rad / max(branchLen, 0.05), 0.0, 1.0);
        float w1 = mix(0.032, 0.018, tRad);
        float w2 = mix(0.022, 0.012, tRad);

        float d1 = sdSegment(p, vec2(0.0), mid);
        float d2 = sdSegment(p, mid, tip);
        float normDist = min(d1 / w1, d2 / w2);

        float radialDecay = exp(-rad * 3.0) * (1.0 - smoothstep(branchLen * 0.62, branchLen * 1.08, rad));
        float filament = exp(-normDist * normDist) * radialDecay * branchAmp;
        accum = max(accum, filament);
    }

    return accum;
}

void main() {
    vec2 c = vUV - 0.5;
    float ca = cos(uAngleRad);
    float sa = sin(uAngleRad);
    vec2 cRot = vec2(c.x * ca - c.y * sa, c.x * sa + c.y * ca);

    // Elongate along cRot.y by compressing cRot.x with uAspect.
    vec2 aniso = vec2(cRot.x * max(uAspect, 0.5), cRot.y);
    float r = length(aniso) * 2.0;

    float quadR = length(c) * 2.0;
    float edgeFade = 1.0 - smoothstep(0.72, 1.0, quadR);

    float core = exp(-r * r * 16.0);
    float halo = exp(-r * r * 2.8);

    float branch = 0.0;
    if (uBranching > 0.5) {
        branch = evalProceduralBranches(cRot, uSeed);
    }

    float strokePhase = clamp(uStrokePhase, 0.0, 1.0);
    float eventTime = clamp(uTime, 0.0, 1.0);
    float strokeEnv = smoothstep(0.0, 0.07, strokePhase) * exp(-strokePhase * 4.2) * (1.0 - strokePhase);
    float eventEnv = 1.0 - smoothstep(0.85, 1.0, eventTime);

    float brightness = (core * 2.4 + halo * 0.72 + branch)
        * max(uIntensity, 0.0) * strokeEnv * eventEnv * edgeFade * clamp(uNightLimbMask, 0.0, 1.0);
    if (brightness < 0.002) discard;

    vec3 coreColor = vec3(0.96, 0.99, 1.00);
    vec3 midHaloColor = vec3(0.54, 0.72, 1.00);
    vec3 outerViolet = vec3(0.62, 0.50, 1.00);
    vec3 haloTint = mix(outerViolet, midHaloColor, clamp(halo, 0.0, 1.0));
    vec3 col = mix(haloTint, coreColor, smoothstep(0.15, 0.85, max(core, branch)));

    fragColor = vec4(col * brightness, brightness);
}
