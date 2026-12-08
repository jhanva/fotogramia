// Sepia: matriz clásica, mezclada por intensidad.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_intensity;
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    vec3 s = vec3(
        dot(c.rgb, vec3(0.393, 0.769, 0.189)),
        dot(c.rgb, vec3(0.349, 0.686, 0.168)),
        dot(c.rgb, vec3(0.272, 0.534, 0.131)));
    gl_FragColor = vec4(clamp(mix(c.rgb, s, u_intensity), 0.0, 1.0), c.a);
}
