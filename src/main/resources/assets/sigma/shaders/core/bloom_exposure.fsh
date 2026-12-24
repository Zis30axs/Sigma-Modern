#version 330

// Adapted from Javier Garduño's MakeUp Ultra Fast 9.6b, composite_vertex.glsl (LGPL-3.0).
#moj_import <minecraft:dynamictransforms.glsl>
uniform sampler2D InSampler;
out vec4 fragColor;

// Approximate each coarse mip sample over its footprint. Only one fragment runs per frame.
vec3 meter(vec2 center, vec2 extent) {
    vec3 sum = vec3(0.0);
    for (int y = 0; y < 6; ++y) {
        for (int x = 0; x < 6; ++x) {
            vec2 delta = (vec2(x, y) - 2.5) * (extent / 6.0);
            sum += textureLod(InSampler, center + delta, 0.0).rgb;
        }
    }
    return sum / 36.0;
}

void main() {
    vec2 size = vec2(textureSize(InSampler, 0));
    vec2 extent = 0.5 * min(size.x, size.y) / size;
    vec3 color = meter(vec2(0.5), extent) + meter(vec2(0.25), extent) + meter(vec2(0.75), extent)
               + meter(vec2(0.25, 0.75), extent) + meter(vec2(0.75, 0.25), extent);
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    // Sigma's LDR target cannot represent values above 1. Keep white highlights eligible in daylight.
    float exposure = max(1.0, exp(-clamp(luma, 0.0005, 100.0)) * 3.03 + 0.6);
    // Source alpha blends this measurement into the previous exposure.
    fragColor = vec4(vec3(exposure), ColorModulator.x);
}
