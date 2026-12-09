#version 330

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    // Color and depth must describe the same surface, including at silhouettes.
    fragColor = vec4(texture(Sampler0, texCoord).rgb, texture(Sampler1, texCoord).r);
}
