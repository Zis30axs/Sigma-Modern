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

// Draw the one-block lattice on the visible face. Drop the face-normal axis so a
// floor lying exactly on an integer Y doesn't read as one solid grid line.
float surfaceGrid(vec3 world, vec3 normal) {
    vec3 footprint = max(fwidth(world), vec3(0.0001));
    vec3 edge = abs(fract(world + 0.5) - 0.5);
    vec3 line = 1.0 - smoothstep(vec3(0.0), footprint * 1.2, edge);
    line *= 1.0 - smoothstep(vec3(0.15), vec3(0.45), footprint);
    if (normal.y >= max(normal.x, normal.z)) return max(line.x, line.z);
    if (normal.x >= normal.z) return max(line.y, line.z);
    return max(line.x, line.y);
}

void main() {
    vec3 scene = texture(SceneSampler, texCoord).rgb;
    float depth = texture(DepthSampler, texCoord).r;
    vec4 point = ClipToWorldRelative * vec4(texCoord * 2.0 - 1.0, depth, 1.0);
    vec3 relative = point.xyz / (abs(point.w) > 1e-7 ? point.w : 1e-7);
    vec3 area = cross(dFdx(relative), dFdy(relative));
    vec3 normal = abs(area) / max(length(area), 1e-8);
    float grid = surfaceGrid(relative + GridAndReveal.xyz, normal);

    // Each expanding spherical pulse intersects the actual walls, steps and floor.
    const float spacing = 12.0;
    float distanceFromSource = length(relative + CameraFromOrigin.xyz);
    float behindFront = 2.0 + 24.0 * CameraFromOrigin.w - distanceFromSource;
    float age = mod(behindFront, spacing);
    float bandDistance = min(age, spacing - age);
    float core = 1.0 - smoothstep(0.06, 0.42, bandDistance);
    float echo = exp(-0.23 * age);
    float facing = 0.40 + dot(normal, vec3(0.23, 0.43, 0.09));
    vec3 sonar = vec3(0.14, 0.89, 0.78) * core * facing;
    sonar += vec3(0.05, 0.53, 0.49) * echo * (0.23 * facing + 0.77 * grid);
    sonar *= smoothstep(-0.44, 0.0, behindFront);

    // Background clear depth is zero with reversed Z and one with forward Z.
    if (depth <= 0.0 || depth >= 1.0) sonar = vec3(0.0);
    fragColor = vec4(mix(sonar, scene, GridAndReveal.w), 1.0);
}
