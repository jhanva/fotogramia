// Tinte: positivo hacia magenta, negativo hacia verde.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_amount;
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    gl_FragColor = vec4(clamp(c.rgb + vec3(0.05, -0.1, 0.05) * u_amount, 0.0, 1.0), c.a);
}
