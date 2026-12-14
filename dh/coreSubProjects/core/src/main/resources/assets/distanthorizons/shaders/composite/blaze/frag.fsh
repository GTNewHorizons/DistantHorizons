#version 330
// needed for "layout(location = 0)" required as as of MC 26.3
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

layout (std140) uniform compositeFragUniformBlock
{
    // inverted model view matrix and projection matrix
    mat4 uDhInvMvmProj;
    
    float uStartFadeBlockDistance;
    float uEndFadeBlockDistance;
    
    bool uFarFadeEnabled;
    bool uIsReverseZDepth;
    bool uDepthIsZeroToPositiveOne;
    
    /** 
     * true if DH's color alpha contains the anti-aliased LOD coverage (see TAA), 
     * otherwise coverage is determined via DH's depth texture.
     */
    bool uUseCoverageAlpha;
};

uniform sampler2D uDhColorTexture;
uniform sampler2D uDhDepthTexture;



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

bool isDrawnTo(float fragmentDepth)
{
    if (uIsReverseZDepth)
    {
        return (fragmentDepth != 0.0f);
    }
    else
    {
        // a fragment depth of "1" means the fragment wasn't drawn to
        return (fragmentDepth != 1.0f);
    }
}

/** 
 * 1.0 = fully DH, 0.0 = fully MC (sky) <br>
 * returns -1 if no LODs were found at or next to this fragment.
 */
float calcFarFadePercent(float fragmentDepth)
{
    if (!isDrawnTo(fragmentDepth))
    {
        // Anti-aliased edge pixels are partially covered by LODs
        // but have no LOD depth, borrow the closest neighboring LOD depth instead
        // otherwise the fade would treat these pixels as infinitely far away
        vec2 texelSize = 1.0 / vec2(textureSize(uDhDepthTexture, 0));
        float closestDistance = -1.0;
        
        // check the 8 adjacent (and center) pixels
        for (int x = -1; x <= 1; x++)
        {
            for (int y = -1; y <= 1; y++)
            {
                vec2 neighborCoord = texCoord + vec2(x, y) * texelSize;
                float neighborDepth = texture(uDhDepthTexture, neighborCoord).r;
                if (isDrawnTo(neighborDepth))
                {
                    float neighborDistance = length(calcViewPosition(neighborDepth, uDhInvMvmProj).xzy);
                    if (closestDistance < 0.0 
                        || neighborDistance < closestDistance)
                    {
                        closestDistance = neighborDistance;
                    }
                }
            }
        }
        
        if (closestDistance < 0.0)
        {
            return -1.0;
        }
        return 1.0 - smoothstep(uStartFadeBlockDistance, uEndFadeBlockDistance, closestDistance);
    }
    
    float dhFragmentDistance = length(calcViewPosition(fragmentDepth, uDhInvMvmProj).xzy);
    return 1.0 - smoothstep(uStartFadeBlockDistance, uEndFadeBlockDistance, dhFragmentDistance);
}


/**
 * Composites DH's color texture into MC's render pass (MC 26.4+). <br><br>
 * 
 * The pipeline depth tests against MC's depth buffer so 
 * DH only lands on pixels MC left empty (IE the sky). <br>
 * The far clip fade is done here (via alpha blending) 
 * instead of in a separate pass, since MC's color texture
 * doesn't contain the current frame's sky until MC's main pass is running.
 */
void main()
{
    float dhDepth = texture(uDhDepthTexture, texCoord).r;
    vec4 dhColor = texture(uDhColorTexture, texCoord);
    
    // How much of this pixel is covered by LODs.
    // When anti-aliasing is active the coverage is accumulated over several jittered frames,
    // using the depth directly would cause edges to flicker between DH and the sky.
    float coverage;
    if (uUseCoverageAlpha)
    {
        coverage = dhColor.a;
    }
    else
    {
        coverage = isDrawnTo(dhDepth) ? 1.0 : 0.0;
    }
    
    // if coverage is near zero then no LODs were drawn to this fragment
    // (0.5 / 255.0) = (~0.001) is a fudge factor to allow for the depth to be slightly above 0 and still work correctly
    if (coverage <= (0.5 / 255.0))
    {
        // use MC's color if no LODs were drawn to this fragment
        discard;
    }
    
    
    if (uFarFadeEnabled)
    {
        float fadePercent = calcFarFadePercent(dhDepth);
        if (fadePercent < 0.0)
        {
            // TAA history with no LODs nearby (IE ghosting), ignore it
            discard;
        }
        coverage *= fadePercent;
    }
    
    fragColor = vec4(dhColor.rgb, coverage);
}
