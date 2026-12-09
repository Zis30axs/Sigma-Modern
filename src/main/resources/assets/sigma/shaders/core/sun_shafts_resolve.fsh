#version 330

uniform sampler2D Sampler0; // Local airlight and surface-depth guide.
layout(std140) uniform SunShafts {
    mat4 InverseViewProjection;
    mat4 CameraToShadow;
    vec4 SunDirection;
    vec4 Light;
};
in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 size = vec2(textureSize(Sampler0, 0));
    vec2 center = texture(Sampler0, texCoord).rg;
    if (center.r < 0.013) {
        fragColor = vec4(0.0, center.g, 0.0, 1.0);
        return;
    }
    vec4 farPoint = InverseViewProjection * vec4(texCoord * 2.0 - 1.0, 0.0, 1.0);
    vec3 ray = farPoint.xyz;
    // This plane contains the eye ray and the sun. Its intersection with the image
    // gives the projected shaft tangent, including when the sun is behind the camera.
    vec3 plane = cross(ray, SunDirection.xyz);
    vec2 tangent = vec2(dot(plane, InverseViewProjection[1].xyz), -dot(plane, InverseViewProjection[0].xyz)) * size;
    vec2 axis = length(tangent) > 0.0001 ? normalize(tangent) : vec2(0.0, 1.0);
    vec2 across = vec2(-axis.y, axis.x) / size;
    vec2 along = axis / size;

    // Smooth preferentially along the light so sparse view-ray samples join into a
    // continuous beam. A near leaf, window frame, or branch keeps its original depth.
    float weight = 2.0;
    float sum = weight * center.r;
    for (int i = 0; i < 6; ++i) {
        vec2 offset = i < 2 ? 2.8 * along : (i < 4 ? 7.4 * along : 1.4 * across);
        float tap = i < 2 ? 1.55 : (i < 4 ? 0.9 : 0.75);
        vec2 sampleValue = texture(Sampler0, texCoord + ((i & 1) == 0 ? offset : -offset)).rg;
        tap *= 1.0 - smoothstep(0.022, 0.15, abs(sampleValue.g - center.g));
        sum += sampleValue.r * tap;
        weight += tap;
    }
    float local = sum / weight;

    // Remove broad, uniformly lit air. A shaft survives when neighboring paths across
    // its width receive less sunlight. Nearby solid silhouettes cannot create a bright halo.
    float radius = max(5.0, size.y * 0.060);
    float background = 0.0;
    for (int i = 0; i < 6; ++i) {
        float offset = (i < 2 ? 0.52 : (i < 4 ? 1.4 : 2.7)) * radius;
        vec2 sampleValue = texture(Sampler0, texCoord + across * ((i & 1) == 0 ? offset : -offset)).rg;
        float nearer = smoothstep(0.04, 0.25, sampleValue.g - center.g);
        background += mix(sampleValue.r, local, 0.9 * nearer);
    }
    float highlight = max(local - background / 6.0 - 0.008, 0.0);
    float rawDepth = 0.005 * center.g / max(1.0 - center.g, 0.0001);
    vec4 hit = farPoint + InverseViewProjection[2] * rawDepth;
    float distance = length(hit.xyz) / max(abs(hit.w), 0.0001);
    float gain = smoothstep(1.8, 7.5, distance) * mix(0.67, 1.0, smoothstep(0.0, 0.08, center.g));
    float radiance = gain * (0.035 * local * local * local + 1.0 - exp2(-4.8 * highlight));
    fragColor = vec4(radiance, center.g, 0.0, 1.0);
}
