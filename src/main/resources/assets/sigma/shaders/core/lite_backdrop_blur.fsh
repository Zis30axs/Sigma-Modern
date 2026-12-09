#version 330
uniform sampler2D InSampler;
layout(std140) uniform Kernel {
    vec4 AxisCenterCount;
    vec4 Offsets;
    vec4 Weights;
};
in vec2 texCoord;
out vec4 fragColor;
void main() {
    vec2 stepUv = AxisCenterCount.xy / vec2(textureSize(InSampler, 0));
    vec4 color = texture(InSampler, texCoord) * AxisCenterCount.z;
    for (int i = 0; i < int(AxisCenterCount.w); ++i) {
        vec2 delta = Offsets[i] * stepUv;
        color += (texture(InSampler, texCoord - delta) + texture(InSampler, texCoord + delta)) * Weights[i];
    }
    fragColor = color;
}
