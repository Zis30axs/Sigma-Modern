#version 330

// Adapted from Javier Garduño's MakeUp Ultra Fast 9.6b (LGPL-3.0).
// composite2_fragment.glsl, lib/motion_blur.glsl and lib/dither.glsl
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0; // current world color
uniform sampler2D Sampler1; // current world depth

in vec2 texCoord;
out vec4 fragColor;

float ditherMakeup(vec2 point) {
    vec2 tile = floor(point * 0.125);
    vec2 rPoint = mix(point, point.yx, mod(tile.x + tile.y, 2.0));
    return fract(dot(vec2(0.24512233375330728, 0.4301597090019468), rPoint)
               + dot(vec2(0.735151469707489, 0.737424373626709), tile));
}

void main() {
    fragColor = textureLod(Sampler0, texCoord, 0.0);
    float depth = textureLod(Sampler1, texCoord, 0.0).r;
    // The vanilla hand is drawn later. Iris packs can already have drawn it in the near depth range.
    float forwardDepth = ColorModulator.z > 0.5 ? depth : 1.0 - depth;
    if (forwardDepth <= 0.7) return;

    vec4 past = ModelViewMat * vec4(texCoord * 2.0 - 1.0, depth, 1.0);
    if (past.w <= 0.00001) return;
    vec2 velocity = texCoord - (past.xy / past.w * 0.5 + 0.5);
    float frameTime = max(ColorModulator.y, 0.001);
    velocity *= ColorModulator.x / ((1.0 + length(velocity)) * (frameTime * 500.0));

    vec2 size = vec2(textureSize(Sampler0, 0));
    if (length(velocity * size) < 0.01) return;
    vec2 margin = min(2.0 / size, vec2(0.5));
    vec2 coord = texCoord - velocity * (1.5 + ditherMakeup(gl_FragCoord.xy));
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 4; ++i, coord += velocity) {
        sum += textureLod(Sampler0, clamp(coord, margin, 1.0 - margin), 0.0).rgb;
    }
    fragColor.rgb = sum * 0.25;
}
