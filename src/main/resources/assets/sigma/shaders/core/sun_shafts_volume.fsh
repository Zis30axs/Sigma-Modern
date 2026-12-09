#version 330

uniform sampler2D Sampler0; // Reversed opaque scene depth.
uniform sampler2D Sampler1; // One world-space light column per texel: R = blocker, G = aperture.
layout(std140) uniform SunShafts {
    mat4 InverseViewProjection;
    mat4 CameraToShadow;
    vec4 SunDirection;
    vec4 Light;
};
in vec2 texCoord;
out vec4 fragColor;

void main() {
    float depth = textureLod(Sampler0, texCoord, 0.0).r;
    float guide = depth / (depth + 0.005);
    vec4 farPoint = InverseViewProjection * vec4(texCoord * 2.0 - 1.0, 0.0, 1.0);
    vec4 nearPoint = farPoint + InverseViewProjection[2];
    vec3 origin = nearPoint.xyz / nearPoint.w;
    // Homogeneous subtraction also works for an infinite far plane and orthographic views.
    vec3 ray = normalize(farPoint.xyz - origin * farPoint.w);
    vec4 surface = farPoint + depth * InverseViewProjection[2];
    float distance = clamp(dot(surface.xyz - origin * surface.w, ray) / max(surface.w, 0.000001), 0.0, 36.0);

    // The two coordinates transverse to the current sun are constant along each beam.
    // Walk this world grid exactly, accumulating the view-ray length inside each lit column.
    vec3 position = (CameraToShadow * vec4(origin, 1.0)).xyz;
    vec3 velocity = mat3(CameraToShadow) * ray;
    vec3 reciprocal = mix(vec3(-1.0), vec3(1.0), greaterThanEqual(velocity, vec3(0.0))) /
        max(abs(velocity), vec3(0.0000001));
    vec3 boxA = -position * reciprocal;
    vec3 boxB = (1.0 - position) * reciprocal;
    vec3 boxNear = min(boxA, boxB), boxFar = max(boxA, boxB);
    float start = max(0.0, max(boxNear.x, max(boxNear.y, boxNear.z)));
    float stop = min(distance, min(boxFar.x, min(boxFar.y, boxFar.z)));
    float opticalLength = 0.0;
    if (stop > start) {
        ivec2 size = textureSize(Sampler1, 0);
        vec2 gridOrigin = position.xy * vec2(size);
        vec2 gridVelocity = velocity.xy * vec2(size);
        vec2 grid = gridOrigin + start * gridVelocity;
        ivec2 cell = clamp(ivec2(floor(grid)), ivec2(0), size - 1);
        ivec2 stepDir = ivec2(sign(gridVelocity));
        vec2 stride = abs(reciprocal.xy) / vec2(size);
        vec2 nextEdge = vec2(cell) + vec2(greaterThanEqual(gridVelocity, vec2(0.0)));
        vec2 crossing = (nextEdge - gridOrigin) * reciprocal.xy / vec2(size);
        crossing = mix(vec2(1e20), crossing, greaterThan(abs(gridVelocity), vec2(0.000001)));

        // The cached light basis remains valid down to cosine 0.985. Even after its
        // shear, a 36-block diagonal crosses at most ceil(36 * 2 * sqrt(2) / 0.985) + 2 cells.
        for (int i = 0; i < 108; ++i) {
            float end = min(stop, min(crossing.x, crossing.y));
            vec2 column = texelFetch(Sampler1, cell, 0).rg;
            float depthRange = column.r - column.g;
            if (depthRange > 0.013) {
                vec2 bounds = (column - position.z) * reciprocal.z;
                float entry = max(start, min(bounds.x, bounds.y));
                float exit = min(end, max(bounds.x, bounds.y));
                if (exit > entry) {
                    // Integral of (1 + k*t)^-2, clipped both to the aperture and to
                    // the first real blocker. It stays continuous across cell boundaries.
                    vec2 border = vec2(min(cell, size - 1 - cell));
                    float weight = smoothstep(0.013, 0.045, depthRange) * smoothstep(0.0, 3.0, min(border.x, border.y));
                    opticalLength += weight * (exit - entry) / ((1.0 + 0.045 * entry) * (1.0 + 0.045 * exit));
                }
            }
            if (end >= stop) break;
            bvec2 crossed = lessThanEqual(crossing, vec2(end + 0.000001));
            cell += ivec2(crossed) * stepDir;
            if (any(lessThan(cell, ivec2(0))) || any(greaterThanEqual(cell, size))) break;
            crossing += vec2(crossed) * stride;
            start = end;
        }
    }

    float forward = clamp(0.5 + 0.5 * dot(ray, SunDirection.xyz), 0.0, 1.0);
    // Keep short window crossings visible, with a softer response to diffuse partial
    // illumination and a stronger highlight along a sustained sunlit path.
    float air = 1.0 - exp2(-0.27 * opticalLength * (0.75 + 0.45 * forward * forward));
    air *= mix(0.36, 1.0, smoothstep(2.15, 5.2, opticalLength));
    // Eyes adapted to a dark room can see a short, side-on window crossing. This
    // term vanishes when the view ray intersects no sunlit air or the eye is in daylight.
    float shoulder = 1.0 + 0.72 * opticalLength;
    air += (1.0 - air) * SunDirection.w * (0.64 * opticalLength) / (shoulder * shoulder);
    fragColor = vec4(air, guide, 0.0, 1.0);
}
