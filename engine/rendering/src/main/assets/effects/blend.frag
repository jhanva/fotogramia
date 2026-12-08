// Fusión de una capa de imagen sobre el resultado del compositor (ADR-0017). Cada píxel de salida
// se lleva al espacio de la imagen ajustada al lienzo deshaciendo la transformación del clip.
precision mediump float;
uniform sampler2D uTexSampler;
uniform sampler2D uImage;
varying vec2 vTexCoord;
uniform float uMode;
uniform float uOpacity;
uniform float uAspect;
uniform vec2 uOffset;
uniform float uScale;
uniform float uRotation;
uniform vec2 uHalfExtent;
uniform vec4 uCrop;
uniform vec2 uFlip;

vec3 softLight(vec3 b, vec3 s) {
    vec3 d = mix(sqrt(b), ((16.0 * b - 12.0) * b + 4.0) * b, step(b, vec3(0.25)));
    vec3 low = b - (1.0 - 2.0 * s) * b * (1.0 - b);
    vec3 high = b + (2.0 * s - 1.0) * (d - b);
    return mix(high, low, step(s, vec3(0.5)));
}

vec3 blend(vec3 b, vec3 s) {
    if (uMode < 0.5) return s;
    if (uMode < 1.5) return b * s;
    if (uMode < 2.5) return 1.0 - (1.0 - b) * (1.0 - s);
    if (uMode < 3.5) return mix(1.0 - 2.0 * (1.0 - b) * (1.0 - s), 2.0 * b * s, step(b, vec3(0.4999)));
    if (uMode < 4.5) return softLight(b, s);
    if (uMode < 5.5) return min(b, s);
    if (uMode < 6.5) return max(b, s);
    if (uMode < 7.5) return min(b + s, 1.0);
    return abs(b - s);
}

void main() {
    vec4 base = texture2D(uTexSampler, vTexCoord);
    vec2 p = vTexCoord * 2.0 - 1.0 - uOffset;
    p.x *= uAspect;
    float c = cos(-uRotation);
    float s = sin(-uRotation);
    p = vec2(c * p.x - s * p.y, s * p.x + c * p.y) / uScale;
    p.x /= uAspect;
    vec2 fit = p / uHalfExtent;
    float inside = step(abs(fit.x), 1.0) * step(abs(fit.y), 1.0);
    vec2 uv = fit * 0.5 + 0.5;
    uv = mix(uv, 1.0 - uv, uFlip);
    vec2 st = vec2(mix(uCrop.x, uCrop.z, uv.x), mix(uCrop.y, uCrop.w, 1.0 - uv.y));
    vec4 top = texture2D(uImage, st);
    vec3 color = top.a > 0.0 ? top.rgb / top.a : vec3(0.0);
    float alpha = top.a * uOpacity * inside;
    gl_FragColor = vec4(mix(base.rgb, clamp(blend(base.rgb, color), 0.0, 1.0), alpha), base.a);
}
