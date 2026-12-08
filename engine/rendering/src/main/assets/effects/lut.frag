// LUT: tabla 3D en un atlas 2D, bilineal en rojo y verde e interpolada entre cortes de azul.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
uniform float uTime;
varying vec2 vTexCoord;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
uniform sampler2D uLut;
uniform float uLutSize;
uniform float uLutColumns;
uniform vec2 uLutAtlas;
uniform float u_intensity;
vec2 slicePoint(float slice, vec2 rg) {
    float column = mod(slice, uLutColumns);
    float row = floor(slice / uLutColumns);
    vec2 pixel = vec2(column, row) * uLutSize + rg * (uLutSize - 1.0) + 0.5;
    return pixel / uLutAtlas;
}
void main() {
    vec4 c = texture2D(uTexSampler, vTexCoord);
    vec3 color = clamp(c.rgb, 0.0, 1.0);
    float b = color.b * (uLutSize - 1.0);
    float b0 = min(floor(b), uLutSize - 2.0);
    float f = b - b0;
    vec3 low = texture2D(uLut, slicePoint(b0, color.rg)).rgb;
    vec3 high = texture2D(uLut, slicePoint(b0 + 1.0, color.rg)).rgb;
    gl_FragColor = vec4(mix(c.rgb, mix(low, high, f), u_intensity), c.a);
}
