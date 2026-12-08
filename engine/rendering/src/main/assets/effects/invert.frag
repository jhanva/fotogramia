// Invertir: mezcla con el negativo.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_intensity;
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    gl_FragColor = vec4(mix(c.rgb, 1.0 - c.rgb, u_intensity), c.a);
}
