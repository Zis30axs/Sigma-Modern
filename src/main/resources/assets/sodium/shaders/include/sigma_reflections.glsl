in vec3 v_ReflectionPosition;
flat in uint v_ReflectionMaterial;
in float v_ReflectionSky;

uniform sampler2D u_ReflectionHistory;
layout(std140) uniform u_ReflectionParams {
    mat4 u_PreviousViewProjection;
    vec4 u_PreviousCameraOffset; // Current camera minus capture camera, raw depth scale
    vec4 u_WorldPhase;           // Camera X/Z modulo 4096, time in seconds modulo 120
    vec4 u_ReflectionSettings;   // Strength, puddle intensity, environment sky contribution, actual rain
};

const float SIGMA_TAU = 6.2831853;

// The field repeats over exactly 4096 world blocks even when the camera origin wraps.
uint sigmaCellHash(ivec2 cell, int period) {
    uvec2 p = uvec2(cell & ivec2(period - 1));
    uint h = (p.x * 0x85ebca6bu) ^ (p.y * 0xc2b2ae35u);
    h = (h ^ (h >> 16u)) * 0x7feb352du;
    return h ^ (h >> 15u);
}

float sigmaCellValue(ivec2 cell, int period) {
    return float(sigmaCellHash(cell, period) & 65535u) / 65535.0;
}

float sigmaNoise(vec2 p, int period) {
    ivec2 cell = ivec2(floor(p));
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = mix(sigmaCellValue(cell, period), sigmaCellValue(cell + ivec2(1, 0), period), f.x);
    float b = mix(sigmaCellValue(cell + ivec2(0, 1), period), sigmaCellValue(cell + ivec2(1, 1), period), f.x);
    return mix(a, b, f.y);
}

float sigmaPuddle(vec2 p, float rain) {
    float basin = sigmaNoise(p * 0.25, 1024);
    float bank = sigmaNoise(p + vec2(17.3, 49.6), 4096);
    float threshold = mix(0.73, 0.46, rain);
    return smoothstep(threshold, threshold + 0.10, 0.74 * basin + 0.26 * bank) * rain;
}

vec2 sigmaRipple(vec2 p, float time) {
    uint h = sigmaCellHash(ivec2(floor(p)), 4096);
    vec2 jitter = vec2(h & 255u, (h >> 8u) & 255u) * (0.30 / 255.0);
    vec2 delta = fract(p) - (0.35 + jitter);
    float radius = length(delta);
    float age = fract(time * 0.75 + float(h >> 16u) / 65536.0);
    float ring = (radius - 0.34 * age) * 29.0;
    float slope = clamp(1.0 - abs(ring), 0.0, 1.0) * ring * (1.0 - age);
    return delta * (slope / max(radius, 0.01));
}

vec2 sigmaWaterSlope(vec2 p, float time) {
    vec2 phase = mod(p, 16.0) * (SIGMA_TAU / 16.0);
    float a = sin(dot(phase, vec2(2.0, 3.0)) + time * (SIGMA_TAU / 6.0));
    float b = sin(dot(phase, vec2(-5.0, 2.0)) - time * (SIGMA_TAU / 4.0));
    return a * vec2(0.014, 0.021) + b * vec2(-0.014, 0.006);
}

bool sigmaHistoryUv(vec4 clip, out vec2 uv) {
    if (clip.w < 0.05) return false;
    uv = clip.xy * (0.5 / clip.w) + 0.5;
    return all(greaterThan(uv, vec2(0.0))) && all(lessThan(uv, vec2(1.0)));
}

float sigmaDepthGap(vec4 clip, float sceneDepth) {
    float scale = u_PreviousCameraOffset.w;
    float rayDepth = (clip.z / clip.w) * scale + (1.0 - scale);
    return sceneDepth - rayDepth; // Positive when the ray is behind the captured surface (reversed Z).
}

float sigmaEdgeWeight(vec2 uv) {
    vec2 edge = min(uv, 1.0 - uv);
    return smoothstep(0.0, 0.055, min(edge.x, edge.y));
}

// No second world draw. Project a bounded ray into the previous opaque color/depth image.
// Clipping, gaps in the depth image and the ends of long rays blend back into the environment.
vec3 sigmaTrace(vec3 origin, vec3 direction, vec3 environment, float openSky) {
    vec4 start = u_PreviousViewProjection * vec4(origin + u_PreviousCameraOffset.xyz, 1.0);
    vec4 stepClip = u_PreviousViewProjection * vec4(direction, 0.0);
    vec2 skyUv;
    if (openSky > 0.01 && sigmaHistoryUv(stepClip, skyUv)) {
        vec4 sky = textureLod(u_ReflectionHistory, skyUv, 0.0);
        if (sky.a == 0.0) environment = mix(environment, sky.rgb, openSky * sigmaEdgeWeight(skyUv));
    }

    float lo = 0.0;
    float hi = 0.38;
    for (int i = 0; i < 6; ++i) {
        vec4 clip = start + stepClip * hi;
        vec2 uv;
        if (!sigmaHistoryUv(clip, uv)) break;
        vec4 hit = textureLod(u_ReflectionHistory, uv, 0.0);
        float gap = sigmaDepthGap(clip, hit.a);
        if (hit.a > 0.0 && gap >= 0.0) {
            for (int j = 0; j < 2; ++j) {
                float middle = (lo + hi) * 0.5;
                vec4 midClip = start + stepClip * middle;
                vec2 midUv;
                if (!sigmaHistoryUv(midClip, midUv)) break;
                vec4 midHit = textureLod(u_ReflectionHistory, midUv, 0.0);
                float midGap = sigmaDepthGap(midClip, midHit.a);
                if (midHit.a > 0.0 && midGap >= 0.0) {
                    hi = middle;
                    clip = midClip;
                    uv = midUv;
                    hit = midHit;
                    gap = midGap;
                } else {
                    lo = middle;
                }
            }
            // Convert the raw depth gap to blocks using the world's 0.05-block perspective near plane.
            float gapInBlocks = gap * clip.w * clip.w / (0.05 + gap * clip.w);
            float thickness = 0.18 + clip.w * 0.005 + (hi - lo) * abs(stepClip.w);
            float confidence = 1.0 - smoothstep(thickness, thickness * 2.0, gapInBlocks);
            confidence *= sigmaEdgeWeight(uv) * (1.0 - smoothstep(26.0, 44.0, hi));
            return mix(environment, hit.rgb, confidence);
        }
        lo = hi;
        hi = 2.05 * hi + 0.85;
    }
    return environment;
}

vec3 sigmaSurfaceReflection(vec3 base) {
    bool water = (v_ReflectionMaterial & 8u) != 0u;
    bool rainExposed = (v_ReflectionMaterial & 16u) != 0u;
    float rain = u_ReflectionSettings.y;
    if ((!water && (!rainExposed || rain <= 0.0)) ||
        u_ReflectionSettings.x <= 0.0 || v_ReflectionPosition.y >= -0.015) return base;

    float distanceToEye = length(v_ReflectionPosition);
    vec2 worldXZ = u_WorldPhase.xz + v_ReflectionPosition.xz;
    float coverage = 1.0;
    if (!water) {
        if (distanceToEye >= 48.0) return base;
        coverage = sigmaPuddle(worldXZ, rain) * (1.0 - smoothstep(32.0, 48.0, distanceToEye));
        if (coverage < 0.008) return base;
    }

    float time = u_WorldPhase.w;
    vec2 slope = water ? sigmaWaterSlope(worldXZ, time) : vec2(0.0);
    float drops = u_ReflectionSettings.w;
    if (rainExposed && drops > 0.0 && distanceToEye < 24.0) {
        slope += sigmaRipple(worldXZ, time) * (drops * 0.075 * (1.0 - smoothstep(12.0, 24.0, distanceToEye)));
    }
    vec3 normal = normalize(vec3(slope.x, 1.0, slope.y));
    vec3 incident = v_ReflectionPosition / distanceToEye;
    vec3 reflected = reflect(incident, normal);
    float grazing = 1.0 - clamp(-dot(normal, incident), 0.0, 1.0);
    float fresnel = mix(water ? 0.28 : 0.20, 0.93, grazing * grazing * grazing);

    float openSky = smoothstep(0.20, 0.95, v_ReflectionSky) * u_ReflectionSettings.z;
    vec3 sky = u_FogColor.rgb * mix(1.0, 0.82, clamp(reflected.y, 0.0, 1.0));
    vec3 environment = mix(base, sky, openSky);
    vec3 light = environment;
    if (distanceToEye < 64.0 && reflected.y > 0.0) {
        vec3 traced = sigmaTrace(v_ReflectionPosition + normal * 0.055, reflected, environment, openSky);
        light = mix(traced, environment, smoothstep(44.0, 64.0, distanceToEye));
    }
    float strength = coverage * u_ReflectionSettings.x;
    vec3 surface = water ? base : base * (1.0 - 0.13 * strength);
    return mix(surface, light, strength * fresnel);
}
