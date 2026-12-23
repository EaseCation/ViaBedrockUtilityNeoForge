#version 150

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
flat in vec4 tint;
flat in float dim;
in vec3 light;
in vec2 texCoord0;

out vec4 fragColor;

// Texture alpha 64/255 is the brightest end of the ramp
const float RAMP_SCALE = 3.984;

// Dark end keeps the darkened base color, bright end leans to white
vec3 ramp(vec3 c, float level) {
    return level < 0.5 ? c * (0.55 + 0.9 * level) : mix(c, vec3(1.0), (level - 0.5) * 1.7);
}

void main() {
    vec4 texel = texture(Sampler0, texCoord0);
    if (texel.r + texel.g + texel.b + texel.a == 0.0) discard;
    vec3 color = texel.rgb * mix(vec3(1.0), light, texel.a);
    if (texel.a <= 0.5) {
        color = mix(color, ramp(tint.rgb, texel.a * RAMP_SCALE) * (1.0 - dim), tint.a);
    }
    fragColor = apply_fog(vec4(color, 1.0) * ColorModulator, sphericalVertexDistance, cylindricalVertexDistance,
            FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
