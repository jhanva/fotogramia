// Aberración cromática: rojo y azul desplazados en horizontal.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_amount;
void main() {
    vec2 offset = vec2(u_amount * uTexelSize.x, 0.0);
    vec4 c = texture2D(uTexSampler, vTexCoord);
    float r = texture2D(uTexSampler, vTexCoord + offset).r;
    float b = texture2D(uTexSampler, vTexCoord - offset).b;
    gl_FragColor = vec4(r, c.g, b, c.a);
}
