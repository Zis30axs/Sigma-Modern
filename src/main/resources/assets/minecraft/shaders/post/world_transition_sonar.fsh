#version 330

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform SonarConfig {
    mat4 ClipToWorldRelative;
    vec4 CameraFromOrigin;
    // Player XZ in half-block cells, floor height relative to feet, reveal amount.
    vec4 SurfaceAndReveal;
    // Two support words followed by two air words for each row, low X first.
    ivec4 SurfaceRows[64];
};

in vec2 texCoord;
out vec4 fragColor;

const int BLOCKED = 0;
const int FLOOR = 1;
const int AIR = 2;

int surfaceAt(ivec2 cell) {
    if (any(lessThan(cell, ivec2(0))) || any(greaterThanEqual(cell, ivec2(64)))) return BLOCKED;
    ivec4 row = SurfaceRows[cell.y];
    int word = cell.x >> 5;
    uint bit = 1u << uint(cell.x & 31);
    if ((uint(row[word]) & bit) != 0u) return FLOOR;
    return (uint(row[2 + word]) & bit) != 0u ? AIR : BLOCKED;
}

// Follow this part of the circular front from the player to the first break in
// the floor. Checking the whole ray prevents a second platform lighting up across a gap.
float firstBreak(vec2 direction, float limit, out int beyond) {
    vec2 origin = SurfaceAndReveal.xy;
    ivec2 stepDir = ivec2(sign(direction));
    ivec2 cell = ivec2(floor(origin));
    beyond = surfaceAt(cell);
    if (beyond != FLOOR) return 0.0;

    vec2 stride = 0.5 / max(abs(direction), vec2(1e-8));
    vec2 fraction = fract(origin);
    vec2 next = mix(fraction, 1.0 - fraction, greaterThan(direction, vec2(0.0))) * stride;
    if (stepDir.x == 0) next.x = 1e8;
    if (stepDir.y == 0) next.y = 1e8;
    for (int i = 0; i < 128; ++i) {
        float distance = min(next.x, next.y);
        if (distance > limit) break;
        bool crossX = next.x <= distance + 0.00001;
        bool crossZ = next.y <= distance + 0.00001;
        if (crossX && crossZ) {
            // Two tiles touching at just one corner do not share a supporting edge.
            int xSide = surfaceAt(cell + ivec2(stepDir.x, 0));
            int zSide = surfaceAt(cell + ivec2(0, stepDir.y));
            if (xSide != FLOOR || zSide != FLOOR) {
                beyond = xSide == AIR || zSide == AIR ? AIR : BLOCKED;
                return distance;
            }
        }
        if (crossX) { cell.x += stepDir.x; next.x += stride.x; }
        if (crossZ) { cell.y += stepDir.y; next.y += stride.y; }
        beyond = surfaceAt(cell);
        if (beyond != FLOOR) return distance;
    }
    beyond = FLOOR;
    return 1e8;
}

vec3 liquid(vec3 fromPlayer, float radius, float pixelWidth) {
    const float speed = 13.0; // blocks per second
    const float tail = 2.25;  // length of the translucent wake in blocks
    float travelled = speed * CameraFromOrigin.w;
    if (radius > travelled + pixelWidth) return vec3(0.0);
    if (surfaceAt(ivec2(floor(SurfaceAndReveal.xy + fromPlayer.xz * 2.0))) != FLOOR) return vec3(0.0);

    int beyond;
    float stop = firstBreak(fromPlayer.xz / max(radius, 1e-6), min(travelled + pixelWidth, radius + tail), beyond);
    if (radius > stop + 0.0001) return vec3(0.0);

    bool pinned = beyond == AIR && travelled >= stop;
    float head = pinned ? stop : travelled;
    float behind = head - radius;
    if (behind > tail) return vec3(0.0);

    // A bright meniscus pulls a broader, soft film behind it. Once the head is
    // pinned, the film settles against the lip instead of replaying the wave.
    float settled = pinned ? 1.0 - exp(-3.0 * (travelled - stop) / speed) : 0.0;
    float width = mix(0.11, 0.065, settled);
    float rim = 1.0 - smoothstep(0.0, width + pixelWidth, abs(behind));
    float coverage = smoothstep(-pixelWidth, pixelWidth, behind);
    float wake = coverage * exp(-max(behind, 0.0) * mix(1.8, 4.5, settled))
               * (1.0 - smoothstep(tail * 0.70, tail, behind));
    return vec3(0.06, 0.49, 0.46) * wake + vec3(0.34, 0.91, 0.83) * rim;
}

void main() {
    vec3 scene = texture(SceneSampler, texCoord).rgb;
    float depth = texture(DepthSampler, texCoord).r;
    vec4 point = ClipToWorldRelative * vec4(texCoord * 2.0 - 1.0, depth, 1.0);
    vec3 relative = point.xyz / (abs(point.w) > 1e-7 ? point.w : 1e-7);
    vec3 fromPlayer = relative + CameraFromOrigin.xyz;
    vec3 normal = cross(dFdx(relative), dFdy(relative));
    if (dot(normal, relative) > 0.0) normal = -normal;
    float radius = length(fromPlayer.xz);
    float pixelWidth = clamp(0.65 * fwidth(radius), 0.006, 0.10);
    vec3 flow = vec3(0.0);
    if (depth > 0.0 && depth < 1.0 && normal.y > max(abs(normal.x), abs(normal.z))
        && abs(fromPlayer.y - SurfaceAndReveal.z) < 0.025 && CameraFromOrigin.w >= 0.0) {
        flow = liquid(fromPlayer, radius, pixelWidth);
    }
    fragColor = vec4(mix(flow, scene, SurfaceAndReveal.w), 1.0);
}
