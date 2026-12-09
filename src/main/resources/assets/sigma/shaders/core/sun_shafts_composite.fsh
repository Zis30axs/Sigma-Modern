#version 330

uniform sampler2D Sampler0; // Low-resolution scattered light and its surface-depth guide.
uniform sampler2D Sampler1; // Full-resolution opaque depth.
layout(std140) uniform SunShafts {
    mat4 InverseViewProjection;
    mat4 CameraToShadow;
    vec4 SunDirection;
    vec4 Light;
};
in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 filtered = texture(Sampler0, texCoord).rg;
    if (filtered.r == 0.0) discard;
    float depth = texture(Sampler1, texCoord).r;
    float guide = depth / (depth + 0.005);
    float scattering = filtered.r;
    if (abs(filtered.g - guide) > 0.018) {
        // Ordinary pixels need just the two filtered reads above. At a silhouette, only
        // neighboring rays which terminate on a compatible surface may contribute.
        ivec2 size = textureSize(Sampler0, 0);
        vec2 pos = texCoord * vec2(size) - 0.5;
        ivec2 base = ivec2(floor(pos));
        vec2 uv = fract(pos);
        float sum = 0.0, weights = 0.0;
        for (int y = 0; y < 2; ++y) {
            for (int x = 0; x < 2; ++x) {
                vec2 sampleValue = texelFetch(Sampler0, clamp(base + ivec2(x, y), ivec2(0), size - 1), 0).rg;
                float delta = abs(sampleValue.g - guide);
                float affinity = 1.0 - smoothstep(0.025, 0.12, delta);
                float weight = (x == 0 ? 1.0 - uv.x : uv.x) * (y == 0 ? 1.0 - uv.y : uv.y) * affinity;
                sum += sampleValue.r * weight;
                weights += weight;
            }
        }
        scattering = sum / max(weights, 0.035);
    }
    fragColor = vec4(Light.rgb * (Light.a * scattering), 1.0);
}
