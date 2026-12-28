#version 300 es
precision highp float;
precision highp int;

in vec2 vQuad;

uniform vec3 uRimColor;
uniform float uPulse;
uniform float uSunlitFactor;
uniform int uIsBillboardStub;

out vec4 fragColor;

void main() {
    float r2 = dot(vQuad, vQuad);
    if (r2 >= 1.0) {
        discard;
    }

    float r = sqrt(max(r2, 0.0));
    float edgeFade = 1.0 - smoothstep(0.74, 1.0, r);
    vec3 rimCol = clamp(uRimColor, 0.0, 1.0);
    float pulse = clamp(uPulse, 0.6, 1.4);
    float sunlit = clamp(uSunlitFactor, 0.0, 1.0);

    if (uIsBillboardStub == 0) {
        // Soft additive aura behind the 3D station mesh that preserves silhouette detail
        float nightBoost = mix(1.16, 0.92, sunlit);
        float glow = exp(-r2 * 3.4) * 0.28 * pulse * nightBoost * edgeFade;
        if (glow < 0.002) {
            discard;
        }
        vec3 color = mix(rimCol, vec3(1.0), 0.20) * glow;
        fragColor = vec4(color, glow);
    } else {
        // Crisp < 6 px LOD billboard stub: focused bright core with station-colored rim
        float core = exp(-r2 * 13.5);
        float ring = exp(-r2 * 3.8) * 0.62;
        float intensity = clamp((core + ring) * edgeFade * pulse, 0.0, 1.0);
        if (intensity < 0.004) {
            discard;
        }
        vec3 coreWhite = vec3(0.97, 0.99, 1.00);
        vec3 color = mix(rimCol, coreWhite, smoothstep(0.15, 0.78, core)) * intensity;
        fragColor = vec4(color, intensity);
    }
}
