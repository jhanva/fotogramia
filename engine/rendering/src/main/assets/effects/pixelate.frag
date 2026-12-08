// Pixelado: cada celda toma el color de su centro.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_size;
void main() {
    vec2 cell = max(u_size, 1.0) * uTexelSize;
    vec2 uv = (floor(vTexCoord / cell) + 0.5) * cell;
    gl_FragColor = texture2D(uTexSampler, min(uv, vec2(1.0)));
}
