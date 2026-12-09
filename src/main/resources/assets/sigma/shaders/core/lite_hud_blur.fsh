#version 330

uniform sampler2D InSampler;
in vec2 texCoord;
out vec4 fragColor;

void main() {
#ifdef HORIZONTAL
    // The screen triangle gives one output texel per derivative, including at odd sizes and the 4K cap.
    // Sample the seven downsampled texel centers directly from the scene, fusing the snapshot and first box pass.
    float dx = abs(dFdx(texCoord.x));
    vec4 sum = vec4(0.0);
    for (int i = -3; i <= 3; ++i) {
        float x = clamp(texCoord.x + float(i) * dx, dx * 0.5, 1.0 - dx * 0.5);
        sum += texture(InSampler, vec2(x, texCoord.y));
    }
    fragColor = sum / 7.0;
#else
    // Linear filtering supplies two equally weighted texels per lookup.
    vec2 stepY = vec2(0.0, 1.0 / float(textureSize(InSampler, 0).y));
    vec4 pairs = texture(InSampler, texCoord - 2.5 * stepY)
               + texture(InSampler, texCoord - 0.5 * stepY)
               + texture(InSampler, texCoord + 1.5 * stepY);
    fragColor = (2.0 * pairs + texture(InSampler, texCoord + 3.0 * stepY)) / 7.0;
#endif
}
