#version 330
// needed for "layout(location = 0)" required as as of MC 26.3
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

layout (std140) uniform fragUniformBlock
{
    // fog uniforms
    vec4 uFogColor;
    float uFogScale;
    float uFogVerticalScale;
    int uFogFalloffType;
    
    // fog config
    float uFarFogStart;
    float uFarFogLength;
    float uFarFogMin;
    float uFarFogRange;
    float uFarFogDensity;
    
    // height fog config
    float uHeightFogStart;
    float uHeightFogLength;
    float uHeightFogMin;
    float uHeightFogRange;
    float uHeightFogDensity;
    
    // ???
    bool uHeightFogEnabled;
    int uHeightFogFalloffType;
    bool uHeightBasedOnCamera;
    float uHeightFogBaseHeight;
    bool uHeightFogAppliesUp;
    bool uHeightFogAppliesDown;
    bool uUseSphericalFog;
    int uHeightFogMixingMode;
    float uCameraBlockYPos;
    
    // inverted model view matrix and projection matrix
    mat4 uInvMvmProj;

    bool uIsReverseZDepth;
    bool uDepthIsZeroToPositiveOne;
    int uFogDebugMode;
};

uniform sampler2D uDhDepthTexture;

// shaderc needs #include
#ifdef DH_COMPILED_WITH_SHADERC
#include <distanthorizons:fog.glsl>
#else
#moj_import <distanthorizons:fog.glsl>
#endif



//====================//
// method definitions //
//====================//

vec3 calcViewPosition(float fragmentDepth, mat4 invMvmProj);



//======//
// main //
//======//

/**
 * Fragment shader for fog.
 * This should be run last so it applies above other affects like Ambient Occlusioning
 */
void main()
{
    float fragmentDepth = texture(uDhDepthTexture, texCoord).r;
    fragColor = vec4(uFogColor.rgb, 0.0);

    bool drawnTo;
    if (uIsReverseZDepth)
    {
        drawnTo = (fragmentDepth > 0);
    }
    else
    {
        // a fragment depth of "1" means the fragment wasn't drawn to,
        // we only want to apply Fog to LODs, not to the sky outside the LODs
        drawnTo = (fragmentDepth < 1.0);
    }

    if (drawnTo)
    {
        int fogDebugMode = uFogDebugMode;
        if (fogDebugMode == 0)
        {
            // render fog based on distance from the camera
            vec3 vertexWorldPos = calcViewPosition(fragmentDepth, uInvMvmProj);
            fragColor.a = getFogThickness(vertexWorldPos);
        }
        else if (fogDebugMode == 1)
        {
            // test code
            
            // render everything with the fog color
            fragColor.a = 1.0;
        }
        else
        {
            // test code.

            // this can be fired by manually changing the fullFogMode to a (normally)
            // invalid value (like 7). 
            // By having a separate if statement defined by
            // a uniform we don't have to worry about GLSL optimizing away different
            // options when testing, causing a bunch of headaches if we just want to render the screen red.

            float depthValue = textureLod(uDhDepthTexture, texCoord, 0).r;
            fragColor.rgb = vec3(depthValue); // Convert depth value to grayscale color
            fragColor.a = 1.0;
        }
    }
}



//================//
// helper methods //
//================//

/** 
 * this method is shared across several shaders,
 * if updated, make sure to update the other versions as well.
 */
vec3 calcViewPosition(float fragmentDepth, mat4 invMvmProj)
{
    // normalized device coordinates
    vec4 ndc = vec4(texCoord.xy, fragmentDepth, 1.0);
    if (uDepthIsZeroToPositiveOne)
    {
        // Z already in [0,1], don't remap
        ndc.xy = ndc.xy * 2.0 - 1.0;
    }
    else
    {
        // UV [0,1] -> NDC [-1,+1]
        ndc.xyz = ndc.xyz * 2.0 - 1.0;
    }

    vec4 eyeCoord = invMvmProj * ndc;
    return eyeCoord.xyz / eyeCoord.w;
}



