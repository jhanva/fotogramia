// Grano: ruido por píxel que cambia 24 veces por segundo.
// highp y un hash sin sin(): con mediump y sin() de argumentos grandes el ruido de la GPU del
// S23 quedaba casi constante y desplazaba la media.
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
uniform float u_amount;
float hash(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    vec2 pixel = floor(vTexCoord / uTexelSize);
    float frame = mod(floor(uTime * 24.0), 512.0);
    float n = hash(pixel + vec2(frame * 37.0, frame * 11.0)) - 0.5;
    gl_FragColor = vec4(clamp(c.rgb + n * u_amount * 0.5, 0.0, 1.0), c.a);
}
