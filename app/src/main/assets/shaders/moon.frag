#version 300 es
precision highp float;
precision highp int;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vWorldTangent;
in vec2 vUv;

uniform sampler2D uMoonTex;
uniform int uHasMoonTex;
uniform vec3 uSunDir;
uniform vec3 uCameraPos;
uniform vec3 uEarthPos;

out vec4 fragColor;

const vec2 TEXEL_STEP = vec2(1.0 / 1024.0, 1.0 / 512.0);

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 T = safeNormalize(vWorldTangent - N * dot(vWorldTangent, N));
    vec3 B = safeNormalize(cross(N, T));
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);

    vec3 albedo;
    vec3 perturbedN = N;
    float geomNdotL = dot(N, L);

    if (uHasMoonTex == 1) {
        vec4 centerSample = texture(uMoonTex, vUv);
        albedo = centerSample.rgb;

        float hCenter = centerSample.a;
        float hEast = texture(uMoonTex, vec2(vUv.x + TEXEL_STEP.x, vUv.y)).a;
        float hSouth = texture(uMoonTex, vec2(vUv.x, clamp(vUv.y + TEXEL_STEP.y, 0.001, 0.999))).a;

        float terminatorRelief = 1.0 - smoothstep(0.0, 0.45, abs(geomNdotL));
        float bumpScale = mix(1.35, 2.85, terminatorRelief);
        float dHdU = (hEast - hCenter) * bumpScale;
        float dHdV = (hSouth - hCenter) * bumpScale;

        // +T is +u (East), +B = cross(N, T) is -v (North)
        perturbedN = safeNormalize(N - T * dHdU + B * dHdV);
    } else {
        albedo = vec3(0.56, 0.55, 0.53);
    }

    float rawNdotL = dot(perturbedN, L);
    float mu0 = max(rawNdotL, 0.0);
    float mu = max(dot(perturbedN, V), 0.02);

    // Lommel-Seeliger lunar regolith backscatter (prevents artificial Lambert limb darkening at Full Moon)
    float lommelSeeliger = (2.0 * mu0) / max(mu0 + mu, 1e-3);

    // High-roughness Oren-Nayar diffuse (sigma = 0.82 rad for porous lunar regolith)
    const float SIGMA2 = 0.6724;
    const float ON_A = 1.0 - 0.5 * (SIGMA2 / (SIGMA2 + 0.33));
    const float ON_B = 0.45 * (SIGMA2 / (SIGMA2 + 0.09));

    vec3 lProj = L - perturbedN * dot(perturbedN, L);
    vec3 vProj = V - perturbedN * dot(perturbedN, V);
    float projDenom = sqrt(max(dot(lProj, lProj) * dot(vProj, vProj), 1e-6));
    float cosAzimuth = clamp(dot(lProj, vProj) / projDenom, -1.0, 1.0);
    float sinAlphaTanBeta = sqrt(max((1.0 - mu0 * mu0) * (1.0 - mu * mu), 0.0)) / max(max(mu0, mu), 0.04);
    float orenNayar = mu0 * (ON_A + ON_B * max(0.0, cosAzimuth) * min(sinAlphaTanBeta, 2.4));

    float solarPenumbra = smoothstep(-0.035, 0.045, rawNdotL);
    float oppositionSurge = 1.0 + 0.16 * pow(clamp(dot(L, V) * 0.5 + 0.5, 1e-4, 1.0), 4.0);
    float regolithReflectance = mix(orenNayar, lommelSeeliger, 0.40) * solarPenumbra * oppositionSurge;

    vec3 sunlitColor = albedo * (regolithReflectance * 1.16);

    // Subtle cool-blue Earthshine ("пепельный свет") on the Earth-facing lunar night hemisphere
    vec3 toEarth = safeNormalize(uEarthPos - vWorldPos);
    float earthFacing = max(dot(perturbedN, toEarth), 0.0);
    float earthPhaseFromMoon = clamp(dot(toEarth, -L) * 0.5 + 0.5, 0.0, 1.0);
    float nightMask = 1.0 - smoothstep(-0.04, 0.09, geomNdotL);
    vec3 earthshine = albedo * vec3(0.42, 0.64, 1.00)
        * (0.032 * earthFacing * (0.35 + 0.65 * earthPhaseFromMoon) * nightMask);

    fragColor = vec4(sunlitColor + earthshine, 1.0);
}
