#version 300 es
precision highp float;
precision highp int;

in vec3 vColor;
in float vEnergy;
in float vProminence;

uniform int uBloomEnabled;
uniform int uIsMoonDisc;
uniform float uMoonIllumFraction;
uniform vec2 uMoonSunDir2D;

out vec4 fragColor;

void main() {
    vec2 p = gl_PointCoord * 2.0 - 1.0;
    p.y = -p.y;
    float r2 = dot(p, p);
    if (r2 > 1.0) {
        discard;
    }

    if (uIsMoonDisc == 1) {
        float r = sqrt(max(r2, 0.0));
        float discRadius = (uBloomEnabled == 1) ? 0.62 : 0.88;
        float f = clamp(uMoonIllumFraction, 0.0, 1.0);

        vec3 moonOut = vec3(0.0);
        if (r <= discRadius + 0.04) {
            vec2 sp = p / max(discRadius, 0.1);
            float sp2 = dot(sp, sp);
            float edgeAa = 1.0 - smoothstep(0.90, 1.04, sqrt(max(sp2, 0.0)));
            float z = sqrt(max(1.0 - min(sp2, 1.0), 0.0));
            vec3 n3 = vec3(sp.x, sp.y, z);

            float cosPhase = clamp(2.0 * f - 1.0, -1.0, 1.0);
            float sinPhase = sqrt(max(1.0 - cosPhase * cosPhase, 0.0));
            vec2 sun2 = uMoonSunDir2D * inversesqrt(max(dot(uMoonSunDir2D, uMoonSunDir2D), 1e-6));
            vec3 sun3 = vec3(sun2.x * sinPhase, sun2.y * sinPhase, cosPhase);

            float ndl = dot(n3, sun3);
            float lit = smoothstep(-0.08, 0.14, ndl) * mix(0.45, 1.0, clamp(ndl, 0.0, 1.0));
            // Subtle lunar maria shading on the Mode 2 planetarium disc
            float maria = 0.86 + 0.14 * sin(sp.x * 3.8 + 0.6) * cos(sp.y * 3.1 - 0.4);
            vec3 daySide = vColor * (maria * lit * 1.15);
            vec3 earthshine = vec3(0.32, 0.50, 0.82) * (0.045 * (1.0 - lit) * (1.0 - 0.65 * f));
            moonOut += (daySide + earthshine) * edgeAa;
        }
        if (uBloomEnabled == 1) {
            float halo = pow(max(1.0 - r, 1e-4), 3.2) * (0.12 + 0.26 * f);
            moonOut += vec3(0.82, 0.88, 1.00) * halo;
        }
        fragColor = vec4(moonOut * vEnergy, 1.0);
        return;
    }

    float r = sqrt(max(r2, 0.0));
    if (uBloomEnabled == 1) {
        float coreTightness = mix(5.5, 14.0, vProminence);
        float core = exp(-r2 * coreTightness);
        float airyHalo = pow(max(1.0 - r, 1e-4), 2.8) * (0.08 + 0.42 * vProminence);
        float spikeMask = (exp(-abs(p.x) * 24.0) + exp(-abs(p.y) * 24.0))
            * pow(max(1.0 - r, 1e-4), 2.3)
            * 0.20
            * smoothstep(0.35, 1.0, vProminence);

        vec3 hotCoreTint = mix(vColor, vec3(1.0), clamp(core * (0.35 + 0.48 * vProminence), 0.0, 0.88));
        vec3 radiance = hotCoreTint * (core * vEnergy) + vColor * ((airyHalo + spikeMask) * vEnergy);
        fragColor = vec4(radiance, 1.0);
    } else {
        float core = exp(-r2 * 5.2) * (1.0 - smoothstep(0.72, 1.0, r));
        vec3 hotCoreTint = mix(vColor, vec3(1.0), clamp(core * 0.42 * vProminence, 0.0, 0.75));
        fragColor = vec4(hotCoreTint * (core * vEnergy), 1.0);
    }
}
