#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec2 aQuadCorner;

uniform mat4 uSkyViewProjMatrix;
uniform vec3 uAnchorEq;
uniform vec2 uHalfSizeNdc;
uniform vec4 uUvRect;

out vec2 vUv;

void main() {
    vec4 clip = uSkyViewProjMatrix * vec4(uAnchorEq, 1.0);
    if (clip.w <= 0.001) {
        vUv = vec2(0.0);
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    vec2 ndcCenter = clip.xy / max(clip.w, 1e-4);
    vec2 cornerNdc = ndcCenter + aQuadCorner * uHalfSizeNdc;
    vec2 t = aQuadCorner * 0.5 + 0.5;

    // Android Canvas top-down Y maps t.y=1 (+Y top) -> uUvRect.y (v0) and t.y=0 (-Y bottom) -> uUvRect.w (v1)
    vUv = vec2(
        mix(uUvRect.x, uUvRect.z, t.x),
        mix(uUvRect.w, uUvRect.y, t.y)
    );
    gl_Position = vec4(cornerNdc, 0.0, 1.0);
}
