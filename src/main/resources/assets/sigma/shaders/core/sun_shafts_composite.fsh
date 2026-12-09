#version 330

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
layout(std140) uniform SunShafts {
    vec4 Sun;
    vec4 Light;
};
in vec2 texCoord;
out vec4 fragColor;

void main() {
    float scattering = texture(Sampler0, texCoord).r;
    float depth = texture(Sampler1, texCoord).r;
    // Scattering accumulates in the air between a surface and the eye. Keep nearby solids sharp.
    // The world uses a reversed-Z perspective with its near plane at 0.05 blocks.
    float distanceFade = smoothstep(1.5, 13.0, 0.05 / max(depth, 0.000001));
    fragColor = vec4(Light.rgb * (Light.a * scattering * distanceFade), 1.0);
}
