#version 330

uniform sampler2D Sampler0;
in vec2 texCoord;
out vec4 fragColor;

void main() {
    // Reversed depth is cleared to zero. Average sky coverage, not depth, to keep thin leaf openings.
    ivec2 size = textureSize(Sampler0, 0);
    ivec2 tile = ivec2(texCoord * vec2((size + 3) / 4)) * 4;
    float sky = 0.0;
    for (int y = 0; y < 4; ++y) {
        for (int x = 0; x < 4; ++x) {
            float depth = texelFetch(Sampler0, min(tile + ivec2(x, y), size - 1), 0).r;
            sky += depth == 0.0 ? 1.0 : 0.0;
        }
    }
    fragColor = vec4(sky * (1.0 / 16.0), 0.0, 0.0, 1.0);
}
