#version 300 es
precision highp float;
precision highp int;

in vec2 vUv;

uniform sampler2D uAtlasTex;
uniform float uAlpha;

out vec4 fragColor;

void main() {
    float alpha = clamp(uAlpha, 0.0, 1.0);
    vec4 texel = texture(uAtlasTex, vUv);
    if (texel.a * alpha < 0.004) {
        discard;
    }
    // Atlas bitmap uses premultiplied alpha (GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
    fragColor = texel * alpha;
}
