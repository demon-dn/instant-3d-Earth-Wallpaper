#version 300 es
precision highp float;
precision highp int;

in vec2 vQuad;

uniform float uBrightness;
uniform float uLimbFade;

out vec4 fragColor;

void main() {
    float r = length(vQuad);
    if (r >= 1.0) {
        discard;
    }

    // Bright white-amber core (#FFF7E0) fading into a soft golden corona (#FFB84D).
    float core = exp(-r * r * 14.0);
    float corona = exp(-r * r * 3.8) * (1.0 - r) * 0.72;
    float edgeFade = smoothstep(1.0, 0.78, r);
    float alpha = clamp((core + corona) * edgeFade * uLimbFade * uBrightness, 0.0, 1.0);
    if (alpha < 0.004) {
        discard;
    }

    vec3 coreColor = vec3(1.0, 0.969, 0.878);
    vec3 coronaColor = vec3(1.0, 0.722, 0.302);
    vec3 color = mix(coronaColor, coreColor, smoothstep(0.08, 0.85, core));

    // Premultiplied alpha (GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
    fragColor = vec4(color * alpha, alpha);
}
