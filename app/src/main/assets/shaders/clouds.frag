#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec2 vCloudUv;

uniform sampler2D uCloudsTex;
uniform vec3 uSunDir;
uniform vec3 uCameraPos;

out vec4 fragColor;

vec3 safeNormalize(vec3 v) {
    return v * inversesqrt(max(dot(v, v), 1e-8));
}

void main() {
    vec3 N = safeNormalize(vWorldNormal);
    vec3 L = safeNormalize(uSunDir);
    vec3 V = safeNormalize(uCameraPos - vWorldPos);

    float rawCloud = dot(texture(uCloudsTex, vCloudUv).rgb, vec3(0.3333333));
    float density = smoothstep(0.08, 0.88, rawCloud);

    float NdotL = dot(N, L);
    float dayIllum = smoothstep(-0.12, 0.24, NdotL);
    float terminatorRim = smoothstep(-0.18, -0.02, NdotL) * (1.0 - smoothstep(0.02, 0.22, NdotL));

    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float limbFade = smoothstep(0.03, 0.22, ndv);

    vec3 dayCloudColor = vec3(0.97, 0.98, 1.00) * (0.28 + 0.72 * clamp(NdotL + 0.12, 0.0, 1.0));
    vec3 sunsetRimColor = vec3(1.00, 0.50, 0.22);
    vec3 nightCloudColor = vec3(0.025, 0.038, 0.068);

    vec3 litCloud = mix(nightCloudColor, dayCloudColor, dayIllum);
    litCloud += sunsetRimColor * (terminatorRim * 0.45);

    float nightAlphaFade = mix(0.32, 0.92, smoothstep(-0.34, 0.08, NdotL));
    float alpha = density * nightAlphaFade * limbFade;

    fragColor = vec4(litCloud, alpha);
}
