#version 330

// Adapted from MakeUp Ultra Fast 9.6b, lib/bloom.glsl and lib/dither.glsl.
// Javier Garduño, LGPL-3.0.
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
in vec2 texCoord;
out vec4 fragColor;

float hash12(vec2 point) {
    point = 0.0002314814814814815 * point + vec2(0.25, 0.0);
    float state = fract(dot(point * point, vec2(3571.0)));
    return fract(state * state * 7142.0);
}

float semiblue(vec2 point) {
    vec2 tile = floor(point * 0.25);
    point = mix(point, point.yx, mod(tile.x + tile.y, 2.0));
    return fract(dot(vec2(0.75487766624669276, 0.569840290998), point) + hash12(tile));
}

vec3 sampleBloom(vec2 uv) {
    return mix(textureLod(Sampler0, uv, 0.0).rgb, textureLod(Sampler1, uv, 0.0).rgb, ColorModulator.z);
}

void main() {
    const int samples = 3;
    vec2 radius = vec2(0.1 * ColorModulator.y, 0.1) / float(samples);
    float dither = semiblue(gl_FragCoord.xy);
    vec3 sum = vec3(0.0);
    for (int i = 0; i < samples; ++i) {
        float shifted = float(i) + dither;
        float angle = fract(shifted * 1.6180339887) * 6.283185307179586;
        vec2 offset = vec2(cos(angle), sin(angle)) * shifted * radius;
        vec2 crossOffset = vec2(-offset.y, offset.x) * 1.25;
        sum += sampleBloom(texCoord + offset) + sampleBloom(texCoord - offset)
             + sampleBloom(texCoord + crossOffset) + sampleBloom(texCoord - crossOffset);
    }
    // RGB-only additive blending preserves the original scene alpha.
    fragColor = vec4(sum * (ColorModulator.x / float(samples * 4)), 0.0);
}
