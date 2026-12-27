#version 300 es
precision highp float;
precision highp int;

in vec2 vUv;
in float vHorizonY;

uniform sampler2D uMilkyWayTex;
uniform float uIntensity;
uniform float uHorizonFade;

out vec4 fragColor;

void main() {
    vec3 raw = texture(uMilkyWayTex, vUv).rgb;
    // Strip subtle ETC2 block quantization floor so deep space stays pure #000000 OLED black
    vec3 lifted = max(raw - vec3(0.011), vec3(0.0));
    vec3 shaped = lifted * sqrt(lifted + vec3(1e-4)) * 1.32;

    // Gentle galactic dust color balance
    vec3 tinted = shaped * vec3(0.96, 0.98, 1.05);

    float horizonAtten = mix(
        1.0,
        mix(0.28, 1.0, smoothstep(-0.28, 0.06, vHorizonY)),
        clamp(uHorizonFade, 0.0, 1.0)
    );

    vec3 glow = tinted * (max(uIntensity, 0.0) * horizonAtten);
    fragColor = vec4(glow, 1.0);
}
