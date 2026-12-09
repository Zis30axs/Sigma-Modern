#version 330
#moj_import <minecraft:fog.glsl>

uniform sampler2D Sampler0;
in vec2 skyUv;
in vec3 atmosphere;
in vec3 cloudShadow;
in vec3 cloudLight;
in vec3 curtainLight;
in vec3 layerWeights;
flat in int theme;
out vec4 fragColor;

void main() {
    vec3 features = texture(Sampler0, skyUv).rgb;
    float mask = theme == 2 ? features.g : features.r;
    float coverage = theme == 2 ? smoothstep(0.09,0.80,mask) : smoothstep(0.018,0.58,mask);
    vec3 cloud = mix(cloudShadow, cloudLight, smoothstep(0.09,0.84,mask));
    vec3 color = mix(atmosphere, cloud, coverage * layerWeights.x);
    if (theme == 3) {
        float curtain = smoothstep(0.035,0.77,features.b) * layerWeights.y;
        color += (1.0 - color) * curtainLight * curtain;
    }
    // The vanilla sky disc is at Y=16. Reuse its distance and live fog uniform so
    // the world horizon still meets the exact fog used for terrain and weather.
    float distance = 16.0 / max(layerWeights.z, 0.0001);
    fragColor = apply_fog(vec4(color, 1.0), distance, distance, 0.0, FogSkyEnd, FogSkyEnd, FogSkyEnd, FogColor);
}
