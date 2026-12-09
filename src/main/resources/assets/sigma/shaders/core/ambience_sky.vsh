#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

layout(std140) uniform SkyAtmosphere {
    vec4 Sun;     // World X/Y, daylight, twilight.
    vec4 Weather; // Rain, thunder, wind phase, theme.
};
in vec3 Position;
in vec2 UV0;
out vec2 skyUv;
out vec3 atmosphere;
out vec3 cloudShadow;
out vec3 cloudLight;
out vec3 curtainLight;
out vec3 layerWeights; // Cloud opacity, aurora opacity, elevation.
flat out int theme;

void main() {
    gl_Position = ProjMat * vec4(mat3(ModelViewMat) * Position, 1.0);
    vec3 dir = Position / 16.0;
    float h = dir.y;
    float day = Sun.z, dusk = Sun.w;
    float rain = Weather.x, thunder = Weather.y;
    float clear = (1.0 - rain) * (1.0 - 0.65 * thunder);
    float solar = max(0.0, dot(dir, vec3(Sun.xy, 0.0)));
    float glow = pow(solar, 6.0);
    theme = int(Weather.w);
    skyUv = UV0;
    vec3 zenith, horizon, silver, shade, sunset;
    float opacity;
    curtainLight = vec3(0.0);
    float aurora = 0.0;
    if (theme == 1) {
        zenith = mix(vec3(0.010,0.023,0.060), vec3(0.11,0.34,0.72), day);
        horizon = mix(vec3(0.045,0.070,0.115), vec3(0.56,0.78,0.94), day);
        silver = mix(vec3(0.13,0.19,0.29), vec3(0.94,0.98,1.00), day);
        shade = mix(vec3(0.044,0.075,0.13), vec3(0.58,0.73,0.89), day);
        sunset = vec3(1.00,0.66,0.39);
        opacity = 0.89;
    } else if (theme == 2) {
        zenith = mix(vec3(0.026,0.017,0.070), vec3(0.32,0.40,0.75), day);
        horizon = mix(vec3(0.11,0.065,0.14), vec3(0.90,0.72,0.73), day);
        silver = mix(vec3(0.22,0.14,0.25), vec3(1.00,0.85,0.72), day);
        shade = mix(vec3(0.076,0.053,0.13), vec3(0.59,0.53,0.69), day);
        sunset = vec3(1.00,0.37,0.29);
        opacity = 0.92;
    } else {
        zenith = mix(vec3(0.008,0.027,0.084), vec3(0.13,0.48,0.66), day);
        horizon = mix(vec3(0.040,0.100,0.145), vec3(0.66,0.87,0.86), day);
        silver = mix(vec3(0.075,0.12,0.18), vec3(0.91,1.00,0.96), day);
        shade = mix(vec3(0.028,0.065,0.11), vec3(0.56,0.78,0.80), day);
        sunset = vec3(0.98,0.66,0.57);
        opacity = mix(0.23,0.56,day);
        float violet = smoothstep(0.28,0.83,h + 0.12 * dir.z);
        curtainLight = mix(vec3(0.13,0.92,0.59), vec3(0.68,0.32,0.95), violet);
        aurora = (1.0 - smoothstep(-0.18,0.075,Sun.y)) * clear * clear;
        // These waves travel along different folds. Integer wind harmonics meet at
        // the cycle boundary; world direction makes the +X seam continuous too.
        float wind = Weather.z * 6.2831853;
        float fold = sin(37.0 * wind + 8.0 * dir.x + 5.0 * dir.z + 2.0 * h);
        float ripple = sin(83.0 * wind - 7.0 * dir.z + 5.0 * h + 0.55 * fold);
        float envelope = aurora * sin(3.14159265 * UV0.y);
        skyUv += envelope * vec2(0.0055 * fold + 0.0023 * ripple, 0.0070 * ripple);
        curtainLight *= 0.98 + 0.14 * fold + 0.075 * ripple;
    }

    vec3 base = mix(horizon, zenith, smoothstep(0.0,0.88,h));
    base = mix(base, ColorModulator.rgb, 0.15 * day);
    float sunlitHaze = dusk * (0.19 + 0.64 * glow) * (1.0 - smoothstep(0.12,0.84,h));
    base = mix(base, sunset, sunlitHaze * clear);
    base = mix(base, silver, 0.12 * glow * day * clear);
    vec3 overcast = mix(vec3(0.031,0.044,0.070), vec3(0.43,0.51,0.58), day) * (1.0 - 0.40 * thunder);
    atmosphere = mix(base, overcast, rain * 0.78);
    cloudLight = mix(mix(silver, sunset, dusk * (0.25 + 0.63 * solar)), overcast * 1.22, rain * 0.84);
    cloudShadow = mix(shade, overcast * 0.73, rain * 0.88);
    layerWeights = vec3(opacity, aurora, h);

    // UVs wrap at world +X. The texture's polar rows meet at the zenith.
    skyUv.x += theme == 3 ? 0.025 * sin(Weather.z * 6.2831853) * (0.5 + 0.5 * h) : Weather.z;
}
