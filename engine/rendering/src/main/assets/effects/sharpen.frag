// Nitidez: realce con la laplaciana de cuatro vecinos.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform float u_amount;
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    vec3 n = texture2D(uTexSampler, vTexCoord + vec2(0.0, uTexelSize.y)).rgb;
    vec3 s = texture2D(uTexSampler, vTexCoord - vec2(0.0, uTexelSize.y)).rgb;
    vec3 e = texture2D(uTexSampler, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb;
    vec3 w = texture2D(uTexSampler, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb;
    vec3 edge = 4.0 * c.rgb - n - s - e - w;
    gl_FragColor = vec4(clamp(c.rgb + u_amount * edge, 0.0, 1.0), c.a);
}
