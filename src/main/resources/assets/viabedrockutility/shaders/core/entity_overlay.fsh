#version 150

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec4 litVertexColor;
in vec4 lightMapColor;
in vec4 hurtOverlay;
in vec4 controllerOverlay;
in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec4 color = texture(Sampler0, texCoord);
#ifdef ALPHA_CUTOUT
    if (color.a < ALPHA_CUTOUT) {
        discard;
    }
#endif
    // Overlay strength interpolates RGB while preserving texture coverage.
    color.rgb = mix(color.rgb, controllerOverlay.rgb, controllerOverlay.a);
    color *= litVertexColor * ColorModulator;
    color.rgb = mix(hurtOverlay.rgb, color.rgb, hurtOverlay.a);
    color *= lightMapColor;
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance,
            FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
