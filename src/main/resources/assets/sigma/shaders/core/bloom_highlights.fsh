#version 330

// Adapted from MakeUp Ultra Fast 9.6b, composite_fragment.glsl and lib/luma.glsl.
// Javier Garduño, LGPL-3.0.
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
in vec2 texCoord;
out vec4 fragColor;

vec3 highlight(vec2 uv, float exposure) {
    vec3 color = textureLod(Sampler0, uv, 0.0).rgb;
    float luma = dot(color * exposure, vec3(0.2126, 0.7152, 0.0722));
    return color * (smoothstep(0.85, 1.0, luma) * 0.5);
}

void main() {
    float exposure = texelFetch(Sampler1, ivec2(0), 0).r;
    vec2 size = vec2(textureSize(Sampler0, 0));
    if (size.y < 256.0) {
        fragColor = vec4(highlight(texCoord, exposure), 1.0);
        return;
    }
    // Threshold each pixel before averaging so that small light sources survive.
    vec2 d = 0.5 / size;
    fragColor = vec4(0.25 * (highlight(texCoord - d, exposure) + highlight(texCoord + d, exposure)
                          + highlight(texCoord + vec2(d.x, -d.y), exposure) + highlight(texCoord + vec2(-d.x, d.y), exposure)), 1.0);
}
