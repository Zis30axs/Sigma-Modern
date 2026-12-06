#version 330

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform SonarConfig {
    mat4 ClipToWorldRelative;
    vec4 CameraFromOrigin;
    vec4 GridAndReveal;
};

in vec2 texCoord;
out vec4 fragColor;

// Distance along the visible face to a voxel seam. The face's constant coordinate
// must be excluded, otherwise an entire wall would be treated as an edge.
float distanceToSeam(vec3 world, vec3 normal) {
    vec3 edge = abs(fract(world + 0.5) - 0.5);
    if (normal.y >= max(normal.x, normal.z)) return min(edge.x, edge.z);
    if (normal.x >= normal.z) return min(edge.y, edge.z);
    return min(edge.x, edge.y);
}

float filament(float distanceToLine, float width, float footprint) {
    return 1.0 - smoothstep(max(0.0, width - footprint), width + footprint, distanceToLine);
}

vec3 surfaceFlow(vec3 fromPlayer, float seam, float seconds) {
    const float tau = 6.2831853;
    const float sectorAngle = tau / 20.0;

    // Oblique radial sheets meet the floor in spokes and bend up the sides of blocks.
    // Use the same field on either side of a crease to keep the strands connected.
    vec2 plane = fromPlayer.xz + fromPlayer.y * vec2(0.33, -0.24);
    float radius = length(plane);
    vec2 direction = plane / max(radius, 0.001);
    float distanceFromPlayer = length(fromPlayer);
    float bend = 0.13 * sin(0.64 * distanceFromPlayer + 2.4 * direction.x)
               + 0.06 * sin(0.94 * distanceFromPlayer - 2.8 * direction.y);
    float angle = radius > 0.001 ? atan(plane.y, plane.x) : 0.0;
    float lane = (angle + bend) / sectorAngle;
    float laneId = floor(lane + 0.5);
    float across = abs(lane - laneId) * sectorAngle * radius;

    // Two nearby threads fan out across each face. At a seam their separation
    // goes to zero; the joined current also runs along a short stretch of the edge.
    float spread = min(0.115, radius * 0.045) * smoothstep(0.025, 0.35, seam);
    float strand = abs(across - spread);
    float footprint = clamp(fwidth(strand) * 0.55, 0.003, 0.075);
    float line = filament(strand, 0.025, footprint);
    float glow = exp(-22.0 * strand);
    float contact = 1.0 - smoothstep(0.10, 0.42, across);
    float rail = contact * filament(seam, 0.032, clamp(fwidth(seam) * 0.55, 0.003, 0.075));
    float merged = max(line, rail);

    // Stagger the travelling tips by direction. A faint trail remains connected
    // to the source after a tip has passed, including where both threads coincide.
    float variation = 0.5 + 0.5 * sin(laneId * sectorAngle * 7.0 + 0.8);
    float travelled = seconds * mix(16.0, 23.0, variation) - distanceFromPlayer;
    float age = mod(travelled, mix(8.5, 12.0, variation));
    float tip = smoothstep(0.0, 0.28, age) * exp(-0.50 * age);
    float arrival = smoothstep(-0.12, 0.22, travelled);
    vec3 stream = vec3(0.06, 0.78, 0.69) * (0.62 * merged + 0.16 * glow);
    stream += vec3(0.52, 1.0, 0.88) * (0.70 * merged + 0.30 * rail) * tip;
    return stream * arrival;
}

void main() {
    vec3 scene = texture(SceneSampler, texCoord).rgb;
    float depth = texture(DepthSampler, texCoord).r;
    vec4 point = ClipToWorldRelative * vec4(texCoord * 2.0 - 1.0, depth, 1.0);
    vec3 relative = point.xyz / (abs(point.w) > 1e-7 ? point.w : 1e-7);
    vec3 normal = abs(cross(dFdx(relative), dFdy(relative)));
    float seam = distanceToSeam(relative + GridAndReveal.xyz, normal);
    vec3 sonar = surfaceFlow(relative + CameraFromOrigin.xyz, seam, CameraFromOrigin.w);

    // Background clear depth is zero with reversed Z and one with forward Z.
    if (depth <= 0.0 || depth >= 1.0) sonar = vec3(0.0);
    fragColor = vec4(mix(sonar, scene, GridAndReveal.w), 1.0);
}
