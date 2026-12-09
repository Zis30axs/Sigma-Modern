#version 330
uniform sampler2D InSampler;
in vec2 texCoord;
out vec4 fragColor;

#ifdef REDUCE_FOUR
const int factor = 4;
#else
const int factor = 2;
#endif

void main() {
    ivec2 pixels = textureSize(InSampler, 0);
    vec2 size = vec2(pixels);
    bvec2 partial = notEqual(pixels % factor, ivec2(0));
    if (!any(partial)) {
#ifdef REDUCE_FOUR
        vec2 stepUv = 1.0 / size;
        vec2 diagonal = vec2(stepUv.x, -stepUv.y);
        fragColor = 0.25 * (texture(InSampler, texCoord - stepUv) + texture(InSampler, texCoord + stepUv)
                           + texture(InSampler, texCoord - diagonal) + texture(InSampler, texCoord + diagonal));
#else
        fragColor = texture(InSampler, texCoord);
#endif
        return;
    }
    // At odd window sizes a box can cover fractions of both end texels. Give those texels their
    // exact coverage to avoid turning a high-frequency pattern into broad stripes during reduction.
    vec2 start = texCoord * size - 0.5 * float(factor);
    vec2 base = mix(floor(start + 0.5), floor(start), partial);
    vec2 fraction = mix(vec2(0.0), start - base, partial);
    vec2 leading = 2.0 - fraction;
    vec2 positions[3], weights[3];
    positions[0] = (base + 0.5 + 1.0 / leading) / size;
    weights[0] = leading / float(factor);
#ifdef REDUCE_FOUR
    positions[1] = (base + 3.0) / size;
    weights[1] = vec2(0.5);
#endif
    positions[factor / 2] = (base + float(factor) + 0.5) / size;
    weights[factor / 2] = fraction / float(factor);
    ivec2 taps = ivec2(factor / 2) + ivec2(partial);
    vec4 total = vec4(0.0);
    for (int y = 0; y < taps.y; ++y)
        for (int x = 0; x < taps.x; ++x)
            total += texture(InSampler, vec2(positions[x].x, positions[y].y)) * weights[x].x * weights[y].y;
    fragColor = total;
}
