#version 300 es
precision highp float;
precision highp int;

in vec2 vLocalUv;
in float vHorizonAtten;

uniform vec3 uPlanetColor;
uniform float uFluxFactor;
uniform float uDiscRadiusUv;
uniform int uHasRings;
uniform int uBloomEnabled;

out vec4 fragColor;

void main() {
    vec2 p = vLocalUv;
    float dist = length(p);
    if (dist > 1.0) {
        discard;
    }

    float discR = clamp(uDiscRadiusUv, 0.15, 0.85);
    float nd = dist / discR;
    float r2 = nd * nd;
    float flux = clamp(uFluxFactor, 0.42, 1.0);
    vec3 baseTint = clamp(uPlanetColor, vec3(0.05), vec3(1.25));

    // Soft anti-aliased limb-darkened mini-disc
    float discAa = 1.0 - smoothstep(0.84, 1.06, nd);
    float mu = sqrt(max(1.0 - min(r2, 1.0), 0.0));
    float limbDarkening = pow(mu, 0.38);
    vec3 coreTint = mix(baseTint, vec3(1.0), 0.16 * limbDarkening);
    vec3 discColor = coreTint * (0.40 + 0.90 * limbDarkening) * flux * discAa;

    // Optional tilted elliptical ring silhouette (Saturn)
    vec3 ringColor = vec3(0.0);
    if (uHasRings == 1) {
        const float tiltCos = 0.9135455; // cos(24 deg)
        const float tiltSin = 0.4067366; // sin(24 deg)
        vec2 pr = vec2(
            p.x * tiltCos - p.y * tiltSin,
            p.x * tiltSin + p.y * tiltCos
        );
        float ringR = length(vec2(pr.x, pr.y / 0.34));
        float innerR = discR * 1.28;
        float outerR = discR * 2.18;
        float ringBand = smoothstep(innerR - 0.06, innerR + 0.04, ringR)
            * (1.0 - smoothstep(outerR - 0.06, outerR + 0.05, ringR));
        float cassini = 0.78 + 0.22 * smoothstep(0.04, 0.12, abs(ringR - mix(innerR, outerR, 0.62)));
        // Occlude the far arc behind the solid planet disc
        float behindMask = (pr.y > 0.0) ? (1.0 - discAa * 0.92) : 1.0;
        vec3 ringTint = mix(baseTint, vec3(0.95, 0.89, 0.74), 0.35);
        ringColor = ringTint * (ringBand * cassini * behindMask * 0.72 * flux);
    }

    // Subtle outer atmospheric halo proportional to planet brightness
    float haloDist = max(dist - discR * 0.82, 0.0);
    float haloFalloff = exp(-haloDist * 5.2);
    float outerFade = 1.0 - smoothstep(0.76, 1.0, dist);
    float haloGain = (uBloomEnabled == 1) ? 0.34 : 0.08;
    vec3 haloColor = mix(baseTint, vec3(0.92, 0.96, 1.0), 0.16)
        * (haloFalloff * outerFade * haloGain * flux);

    vec3 outColor = (discColor + ringColor + haloColor) * clamp(vHorizonAtten, 0.0, 1.0);
    if (max(outColor.r, max(outColor.g, outColor.b)) < 0.002) {
        discard;
    }

    fragColor = vec4(outColor, 1.0);
}
