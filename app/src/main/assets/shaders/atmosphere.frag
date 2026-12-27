#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vWorldNormal;

uniform vec3 uSunDir;
uniform vec3 uCameraPos;

out vec4 fragColor;

// For r_earth = 1.0 and r_atmosphere = 1.045 on GL_FRONT-culled shell:
// sqrt(1.0 - (1.0 / 1.045)^2) = 0.290293
const float HORIZON_BACK_NDV = 0.2903;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);
    vec3 L = safeNormalize(uSunDir);

    float backNdv = clamp(-dot(N, V), 0.0, 1.0);
    float radial = clamp(backNdv / HORIZON_BACK_NDV, 0.0, 1.0);
    float opticalDepth = pow(max(radial, 1e-4), 2.35) * smoothstep(0.0, 0.08, radial);

    float sunDot = dot(N, L);
    float dayScatter = smoothstep(-0.18, 0.36, sunDot);
    float sunsetZone = smoothstep(-0.26, -0.02, sunDot) * (1.0 - smoothstep(0.02, 0.32, sunDot));
    float forwardScatter = pow(clamp(dot(-V, L) * 0.5 + 0.5, 1e-4, 1.0), 3.0);

    vec3 rayleighBlue = vec3(0.22, 0.58, 1.00);
    vec3 sunsetAmber = vec3(0.98, 0.45, 0.14);

    float nightFade = mix(0.035, 1.0, smoothstep(-0.38, 0.12, sunDot));
    vec3 scatterColor = rayleighBlue * dayScatter + sunsetAmber * (sunsetZone * (0.55 + 0.45 * forwardScatter));
    vec3 glow = scatterColor * (opticalDepth * nightFade * 0.86);

    fragColor = vec4(glow, 1.0);
}
