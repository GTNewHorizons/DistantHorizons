#version 330 core

#include <distanthorizons:terrain_decode.glsl>

out vec4 vPos;
out vec4 vertexColor;
out vec3 vertexWorldPos;
out float vertexYPos;
// block-grid position used to generate texture UVs, fract() of this repeats per block
out vec3 vBlockPos;
flat out uint vNormalIndex;
flat out uint vTextureTileId;
out vec2 vModelUv;
flat out uint vUsesModelUv;

uniform bool uIsWhiteWorld;

uniform mat4 uCombinedMatrix;
uniform vec3 uModelOffset;
uniform float uWorldYOffset;

uniform sampler2D uLightMap;
/** where a light level is in its light map texel, 0.5 is the middle */
uniform float uLightTexelOffset;
uniform float uMircoOffset;

uniform float uEarthRadius;

uniform float uFrameMod8;
uniform float uViewWidth;
uniform float uViewHeight;

// fraction of their distance flat models are pulled toward the camera
const float FLAT_MODEL_PULL = 0.001;


vec2 jitterOffsets[8] = vec2[8](
    vec2( 0.125, -0.375),
    vec2(-0.125,  0.375),
    vec2( 0.625,  0.125),
    vec2( 0.375, -0.625),
    vec2(-0.625,  0.625),
    vec2(-0.875, -0.125),
    vec2( 0.375, -0.875),
    vec2( 0.875,  0.875)
);

vec2 TAAJitter(vec2 coord, float w)
{
    vec2 offset = jitterOffsets[int(uFrameMod8)] * (w / vec2(uViewWidth, uViewHeight));
    return coord + offset;
}

/** 
 * Mixes the light map's texels itself: how the texture is filtered depends on what MC and other mods
 * drew last, between two texels the LODs would flicker.
 */
vec3 getLight(vec2 texel)
{
    ivec2 low = ivec2(texel);
    ivec2 high = min(low + 1, 15);
    vec2 share = texel - vec2(low);
    return mix(
        mix(texelFetch(uLightMap, low, 0).rgb, texelFetch(uLightMap, ivec2(high.x, low.y), 0).rgb, share.x),
        mix(texelFetch(uLightMap, ivec2(low.x, high.y), 0).rgb, texelFetch(uLightMap, high, 0).rgb, share.x),
        share.y);
}

/** 
 * Vertex Shader
 * 
 * author: James Seibel
 * author: TomTheFurry
 * author: stduhpf
 * updated: coolGi
 *
 * version: 2025-12-22
 */
void main()
{
    DhVertex vertex = dh_decodeVertex(gl_VertexID);
    vec3 position = vertex.position;
    vModelUv = vertex.modelUv;
    vUsesModelUv = vertex.flags & DH_MODEL_UV_FLAG;
    
    vPos = vec4(position, vertex.meta); // This is so it can be passed to the fragment shader
    
    vBlockPos = position;
    vNormalIndex = vertex.normalIndex;
    vTextureTileId = vertex.textureTileId;
    
    vertexWorldPos = position + uModelOffset;
    
    vertexYPos = position.y + uWorldYOffset;
    
    uint meta = vertex.meta;
    
    uint mirco = (meta & 0xFF00u) >> 8u; // mirco offset which is a xyz 2bit value
    // 0b00 = no offset
    // 0b01 = positive offset
    // 0b11 = negative offset
    // format is: 0b00zzyyxx
    float mx = (mirco & 1u)!=0u ? uMircoOffset : 0.0;
    mx = (mirco & 2u)!=0u ? -mx : mx;
    //float my = (mirco & 4u)!=0u ? uMircoOffset : 0.0;
    //my = (mirco & 8u)!=0u ? -my : my;
    float mz = (mirco & 16u)!=0u ? uMircoOffset : 0.0;
    mz = (mirco & 32u)!=0u ? -mz : mz;
    
    vertexWorldPos.x += mx;
    //vertexWorldPos.y += my;
    vertexWorldPos.z += mz;
    
    // apply the earth curvature if needed
    if (uEarthRadius < -1.0f || uEarthRadius > 1.0f)
    {
        // vertex transformation logic - stduhpf
        float localRadius = uEarthRadius + vertexYPos;
        float phi = length(vertexWorldPos.xz) / localRadius;
        vertexWorldPos.y += (cos(phi) - 1.0) * localRadius;
        vertexWorldPos.xz = vertexWorldPos.xz * sin(phi) / phi;
    }
    
    uint lights = meta & 0xFFu;
    vec2 lightLevels = vec2(float(lights / 16u), mod(float(lights), 16.0));
    vertexColor = vec4(getLight(clamp(lightLevels + uLightTexelOffset - 0.5, 0.0, 15.0)), 1.0);
    
    if (!uIsWhiteWorld)
    {
        vertexColor *= vertex.color;
    }
    
    // keeps flat models from z-fighting with the block behind them
    if ((vertex.flags & DH_FLAT_NEAR_SIDE_FLAG) != 0u)
    {
        vertexWorldPos *= 1.0 - FLAT_MODEL_PULL;
    }
    
    gl_Position = uCombinedMatrix * vec4(vertexWorldPos, 1.0);

    // -1 if TAA is diabled
    if (uFrameMod8 >= 0.0)
    {
        // jittering the model around is necessary to smooth out TAA properly
        gl_Position.xy = TAAJitter(gl_Position.xy, gl_Position.w);
    }
}
