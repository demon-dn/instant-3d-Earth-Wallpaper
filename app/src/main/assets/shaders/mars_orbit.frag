#version 300 es
precision highp float;

uniform vec4 uColor;

out vec4 fragColor;

void main() {
    // Straight alpha output used with GL_SRC_ALPHA / GL_ONE_MINUS_SRC_ALPHA.
    fragColor = uColor;
}
