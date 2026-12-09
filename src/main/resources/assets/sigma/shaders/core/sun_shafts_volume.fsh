#version 330

uniform sampler2D Sampler0; // Full-resolution reversed scene depth.
uniform sampler2D Sampler1; // Distance to the first block along parallel sunlight rays.
layout(std140) uniform SunShafts {
    mat4 InverseViewProjection;
    mat4 CameraToShadow;
    vec4 SunDirection;
    vec4 Light;
};
in vec2 texCoord;
out vec4 fragColor;

// The shadow map is a local volume. Its boundaries must never act like the sides of a building.
float confidence(vec3 p) {
    vec3 edge = min(p, 1.0 - p);
    return smoothstep(0.0, 0.065, min(edge.z, min(edge.x, edge.y)));
}

float sunlight(vec3 p) {
    float blocker = textureLod(Sampler1, p.xy, 0.0).r;
    return smoothstep(p.z - 0.004, p.z - 0.001, blocker);
}

void main() {
    float depth = textureLod(Sampler0, texCoord, 0.0).r;
    float guide = depth / (depth + 0.005);
    vec4 hit = InverseViewProjection * vec4(texCoord * 2.0 - 1.0, depth, 1.0);
    float magnitude = max(length(hit.xyz), 0.00001);
    vec3 ray = hit.xyz / magnitude;
    float distance = min(36.0, magnitude / max(abs(hit.w), 0.00001));
    if (distance <= 1.8) {
        fragColor = vec4(0.0, guide, 0.0, 1.0);
        return;
    }
    float lit = 0.0, shade = 0.0, edges = 0.0;

    // An affine orthographic transform makes every step an add in shadow space,
    // independent of screen location or whether the solar disk is directly visible.
    vec3 origin = CameraToShadow[3].xyz;
    vec3 travel = mat3(CameraToShadow) * ray;
    // Fixed distances keep the sample planes stationary as foreground depth changes.
    // Truncate only the last interval at its surface; short rays exit the loop early.
    float start = 0.0;
    for (int i = 0; i < 8; ++i) {
        if (start >= distance) break;
        float n = float(i + 1);
        float end = min(distance, 0.41 * n * (n + 3.0));
        float t = 0.5 * (start + end);
        float segment = end - start;
        start = end;
        vec3 p = origin + t * travel;
        float inside = confidence(p);
        if (inside <= 0.0) continue;
        float transmission = 1.0 / (1.0 + 0.055 * t);
        float mass = segment * transmission * transmission * inside * smoothstep(0.0, 4.0, t);
        float lightAtPoint = sunlight(p);
        lit += mass * lightAtPoint;
        shade += mass * (1.0 - lightAtPoint);
        if ((i & 1) == 0 && lightAtPoint > 0.0) {
            // Probe a neighboring air column at the same world height. Near a window or a sunlit
            // canopy gap this detects a lit corridor even when the entire central ray is illuminated.
            int side = i / 2;
            vec3 lateral = (side & 1) == 0 ? CameraToShadow[2].xyz : CameraToShadow[0].xyz;
            if (side >= 2) lateral = -lateral;
            vec3 other = p + lateral * (2.7 + 0.035 * t);
            edges += 2.0 * mass * lightAtPoint * confidence(other) * (1.0 - sunlight(other));
        }
    }

    // A local shadow transition provides contrast; wide-open terrain receives only a trace of airlight.
    float chord = 1.0 / max(lit + shade, 0.001);
    float contrast = clamp(2.4 * shade * chord + 3.0 * edges / max(lit, 0.001), 0.0, 1.0);
    float forward = 0.5 + 0.5 * dot(ray, SunDirection.xyz);
    float phaseLight = 0.77 + 0.53 * forward * forward;
    float scattering = (lit / (lit + 6.0)) * (0.008 + 1.75 * contrast) * phaseLight;
    fragColor = vec4(1.0 - exp2(-1.75 * scattering), guide, 0.0, 1.0);
}
