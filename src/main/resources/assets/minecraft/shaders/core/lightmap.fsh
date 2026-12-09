#version 330

layout(std140) uniform LightmapInfo {
    float SkyFactor;
    float BlockFactor;
    float NightVisionFactor;
    float DarknessScale;
    float BossOverlayWorldDarkeningFactor;
    float BrightnessFactor;
    vec3 BlockLightTint;
    vec3 SkyLightColor;
    vec3 AmbientColor;
    vec3 NightVisionColor;
    vec4 Ambience; // strength, daylight, low sun, local rain
} lightmapInfo;

in vec2 texCoord;

out vec4 fragColor;

float get_brightness(float level) {
    return level / (4.0 - 3.0 * level);
}

vec3 notGamma(vec3 color) {
    float maxComponent = max(max(color.x, color.y), color.z);
    float maxInverted = 1.0f - maxComponent;
    float maxScaled = 1.0f - maxInverted * maxInverted * maxInverted * maxInverted;
    return color * (maxScaled / maxComponent);
}

float parabolicMixFactor(float level) {
    return (2.0 * level - 1.0) * (2.0 * level - 1.0);
}

void main() {
    // Calculate block and sky brightness levels based on texture coordinates
    float block_level = floor(texCoord.x * 16) / 15;
    float sky_level = floor(texCoord.y * 16) / 15;

    float block_brightness = get_brightness(block_level) * lightmapInfo.BlockFactor;
    float sky_brightness = get_brightness(sky_level) * lightmapInfo.SkyFactor;

    // Calculate ambient color with or without night vision
    vec3 nightVisionColor = lightmapInfo.NightVisionColor * lightmapInfo.NightVisionFactor;
    vec3 color = max(lightmapInfo.AmbientColor, nightVisionColor);

    vec3 skyLight = lightmapInfo.SkyLightColor * sky_brightness;
    vec3 blockTint = mix(lightmapInfo.BlockLightTint, vec3(1.0), 0.9 * parabolicMixFactor(block_level));
    if (lightmapInfo.Ambience.x > 0.0) {
        float strength = lightmapInfo.Ambience.x;
        float daylight = lightmapInfo.Ambience.y;
        float lowSun = lightmapInfo.Ambience.z;
        float rain = lightmapInfo.Ambience.w;

        // Open skylight carries the sun's warmth. Shaded skylight is cooler, with a little indirect fill.
        float openSky = smoothstep(0.60, 1.0, sky_level);
        vec3 sunTint = mix(vec3(1.08, 0.97, 0.80), vec3(1.42, 0.87, 0.52), lowSun);
        vec3 clearLight = skyLight * mix(vec3(0.76, 0.92, 1.16), sunTint, openSky);
        vec3 ambientSky = lightmapInfo.SkyLightColor * (sky_level * lightmapInfo.SkyFactor);
        clearLight += ambientSky * ((1.0 - openSky) * vec3(0.035, 0.080, 0.135));

        // Cloud cover softens overhead sun and fills partially shaded surfaces. Zero skylight stays unlit.
        vec3 cloudLight = skyLight * vec3(0.81, 0.87, 0.98)
                        + ambientSky * ((1.0 - sky_level) * vec3(0.24, 0.30, 0.38));
        skyLight = mix(skyLight, mix(clearLight, cloudLight, rain), strength * daylight);

        // Preserve the luminance of the block-light contribution while shifting lamps towards amber.
        const vec3 luminance = vec3(0.2126, 0.7152, 0.0722);
        vec3 warmTint = blockTint * mix(vec3(1.19, 0.90, 0.56), vec3(1.10, 0.94, 0.68), smoothstep(0.68, 1.0, block_level));
        warmTint *= dot(blockTint, luminance) / max(dot(warmTint, luminance), 0.0001);
        blockTint = mix(blockTint, warmTint, strength);
    }
    color += skyLight;
    color += blockTint * block_brightness;

    // Apply boss overlay darkening effect
    color = mix(color, color * vec3(0.7, 0.6, 0.6), lightmapInfo.BossOverlayWorldDarkeningFactor);

    // Apply darkness effect scale
    color = color - vec3(lightmapInfo.DarknessScale);

    // Apply brightness
    color = clamp(color, 0.0, 1.0);
    vec3 notGamma = notGamma(color);
    color = mix(color, notGamma, lightmapInfo.BrightnessFactor);

    fragColor = vec4(color, 1.0);
}
