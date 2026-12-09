#version 330

uniform sampler2D Sampler0;
layout(std140) uniform SunShafts {
    vec4 Sun;   // Projected sun center and disk radii in viewport UV.
    vec4 Light; // RGB scattering tint and effective strength.
};
in vec2 texCoord;
out vec4 fragColor;

float skyAt(vec2 p, float outside) {
    if (any(lessThan(p, vec2(0.0))) || any(greaterThan(p, vec2(1.0)))) return outside;
    return textureLod(Sampler0, p, 0.0).r;
}

float diskVisibility() {
    const vec2 taps[6] = vec2[6](
        vec2(0.40, 0.0), vec2(0.0, 0.40),
        vec2(0.80, 0.33), vec2(-0.33, 0.80), vec2(-0.80, 0.33), vec2(-0.33, -0.80));
    // No visibility evidence beyond the viewport: never extend a bright border texel across the disk.
    float visible = skyAt(Sun.xy, 0.0);
    for (int i = 0; i < 6; ++i) {
        vec2 offset = taps[i] * Sun.zw;
        visible += skyAt(Sun.xy + offset, 0.0) + skyAt(Sun.xy - offset, 0.0);
    }
    return visible / 13.0;
}

void main() {
    vec2 fromSun = texCoord - Sun.xy;
    vec2 inDiskRadii = fromSun / Sun.zw;
    float radius = length(inDiskRadii);
    float falloff = 1.0 - smoothstep(2.0, 22.0, radius);
    float source = falloff > 0.0 ? diskVisibility() : 0.0;
    float beam = 0.0;
    if (source > 0.0) {
        // Angular neighbors separate lit corridors from the shadows of branches and columns.
        // Sampling at fixed positions along the ray keeps the shafts stationary when the camera stops.
        const int steps = 20;
        vec2 across = vec2(-inDiskRadii.y, inDiskRadii.x) * Sun.zw * 0.16;
        // Integrate only the visible segment when an edge clips the source. Missing side data should
        // not invent a silhouette or shafts in a completely clear sky.
        vec2 clipped = max(-Sun.xy, Sun.xy - 1.0) / max(abs(fromSun), vec2(0.00001));
        float enter = clamp(max(clipped.x, clipped.y), 0.0, 1.0);
        float along = 0.0, middle = 0.0, left = 0.0, right = 0.0;
        for (int i = 0; i < steps; ++i) {
            float t = mix(enter, 1.0, (float(i) + 0.5) / float(steps));
            vec2 p = Sun.xy + fromSun * t;
            float center = textureLod(Sampler0, p, 0.0).r;
            along += center;
            if ((i & 1) == 0) {
                vec2 offset = across * t;
                middle += center;
                left += skyAt(p - offset, center);
                right += skyAt(p + offset, center);
            }
        }
        along *= 1.0 / float(steps);
        middle *= 2.0 / float(steps);
        left *= 2.0 / float(steps);
        right *= 2.0 / float(steps);
        float angularLight = max(middle - 0.5 * (left + right), 0.0);
        float aperture = along * (1.0 - min(left, right));
        // Uniform clear sky has no silhouettes to cast rays. Keep only the small solar aureole there.
        float aureole = 0.035 * (1.0 - smoothstep(0.3, 3.5, radius));
        beam = min(1.0, 2.8 * angularLight + 0.75 * aperture + aureole) * sqrt(source) * falloff;
    }
    fragColor = vec4(beam, 0.0, 0.0, 1.0);
}
