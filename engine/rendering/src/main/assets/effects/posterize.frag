// Posterizar: reduce cada canal a un número de niveles.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_levels;
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    float steps = max(floor(u_levels + 0.5), 2.0) - 1.0;
    gl_FragColor = vec4(floor(c.rgb * steps + 0.5) / steps, c.a);
}
