// Saturación: mezcla con la luminancia (Rec. 709).
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_amount;
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    float l = dot(c.rgb, LUMA);
    gl_FragColor = vec4(clamp(mix(vec3(l), c.rgb, 1.0 + u_amount), 0.0, 1.0), c.a);
}
