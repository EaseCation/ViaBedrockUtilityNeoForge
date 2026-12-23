#version 150

// Like entity_emissive_alpha, but the vertex color is the external glow color (alpha = blend amount)
// and the overlay coordinate carries the dim level. Keep shader sources ASCII for strict drivers.
#moj_import <minecraft:light.glsl>
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform sampler2D Sampler2;

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
flat out vec4 tint;
flat out float dim;
out vec3 light;
out vec2 texCoord0;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    tint = Color;
    dim = float(UV1.x) / 255.0;
    light = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, vec4(1.0)).rgb * texelFetch(Sampler2, UV2 / 16, 0).rgb;
    texCoord0 = UV0;
}
