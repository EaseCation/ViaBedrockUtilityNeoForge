#version 150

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

uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
out vec4 litVertexColor;
out vec4 lightMapColor;
out vec4 hurtOverlay;
out vec4 controllerOverlay;
out vec2 texCoord;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    litVertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, vec4(1.0));
    lightMapColor = texelFetch(Sampler2, UV2 / 16, 0);
    hurtOverlay = texelFetch(Sampler1, UV1, 0);
    controllerOverlay = Color;
    texCoord = UV0;
}
