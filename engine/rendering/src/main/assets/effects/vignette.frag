// Viñeta: oscurece según la distancia al centro (0 centro, 1 esquina).
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_amount;
uniform float u_softness;
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    float d = distance(vTexCoord, vec2(0.5)) * 1.41421356;
    float v = smoothstep(1.0 - u_softness, 1.0, d);
    gl_FragColor = vec4(c.rgb * (1.0 - u_amount * v), c.a);
}
