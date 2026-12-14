#version 330
// needed for "layout(location = 0)" required as as of MC 26.3
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;


uniform sampler2D uCurrentColorSampler;
uniform sampler2D uCurrentDepthSampler;

uniform sampler2D uHistoryColorSampler;

layout (std140) uniform fragUniformBlock
{
    mat4 uDhProjectionInverse;
    mat4 uDhModelViewInverse;
    mat4 uDhInvMvmProj;

    mat4 uDhPrevProjMvm;

    float uCameraOffsetX;
    float uCameraOffsetY;
    float uCameraOffsetZ;
    
    float uViewWidth;
    float uViewHeight;

    bool uDepthIsZeroToPositiveOne;
    bool uIsReverseZDepth;
    
    /**
     * If true the alpha channel is used to denote how much of each pixel
     * is covered an LOD. <br>
     * That alpha is used to composite DH into MC without the jittered 
     * LOD/sky edges shimmering (Needed for MC 26.4+).
     */
    bool uOutputCoverage;
};



vec2 neighbourhoodOffsets[8] = vec2[8]
(
    vec2(-1.0, -1.0), vec2( 0.0, -1.0), vec2( 1.0, -1.0),
    vec2(-1.0,  0.0),                   vec2( 1.0,  0.0),
    vec2(-1.0,  1.0), vec2( 0.0,  1.0), vec2( 1.0,  1.0)
);

/** 
 * based on calcViewPosition
 * which is shared across several shaders,
 * if updated, make sure to update the other versions as well.
 */
vec4 calcNdc(float fragmentDepth, mat4 invMvmProj)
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

    return ndc;
}

vec2 reprojectDh(float fragmentDepth, mat4 invMvmProj)
{
    vec4 ndc = calcNdc(fragmentDepth, invMvmProj);
    
    vec4 viewPosPrev = uDhProjectionInverse * ndc;
    viewPosPrev /= viewPosPrev.w;
    viewPosPrev = uDhModelViewInverse * viewPosPrev;

    vec4 previousPosition =
        uDhPrevProjMvm
        * (viewPosPrev + vec4(uCameraOffsetX, uCameraOffsetY, uCameraOffsetZ, 0.0));

    return (previousPosition.xy / previousPosition.w) * 0.5 + 0.5;
}

/** 
 * Returns how much of the pixel is covered by LODs.
 * If coverage isn't requested the existing alpha is returned unchanged.
 */
float calcCoverage(vec2 coord, float currentAlpha)
{
    if (!uOutputCoverage)
    {
        return currentAlpha;
    }
    
    float fragmentDepth = textureLod(uCurrentDepthSampler, coord, 0.0).r;
    bool drawnTo;
    if (uIsReverseZDepth)
    {
        drawnTo = (fragmentDepth != 0.0);
    }
    else
    {
        // a fragment depth of "1" means the fragment wasn't drawn to
        drawnTo = (fragmentDepth != 1.0);
    }
    return drawnTo ? 1.0 : 0.0;
}

/** returns the current color and coverage at the given position */
vec4 getCurrentColor(vec2 texPos)
{
    vec4 color = textureLod(uCurrentColorSampler, texPos, 0.0);
    color.a = calcCoverage(texPos, color.a);
    return color;
}

vec4 neighborClamp(vec4 current, vec4 historySample, vec2 texelSize)
{
    vec4 minColor = current;
    vec4 maxColor = current;
    for (int i = 0; i < 8; i++)
    {
        vec2 texPos = texCoord + neighbourhoodOffsets[i] * texelSize;
        vec4 color = getCurrentColor(texPos);
        minColor = min(minColor, color);
        maxColor = max(maxColor, color);
    }
    return clamp(historySample, minColor, maxColor);
}

/** aka "TAA" */
vec4 TemporalAntiAlias(vec4 currentColor)
{
    float dhDepth = textureLod(uCurrentDepthSampler, texCoord, 0.0f).r;
    vec2 prvCoord = reprojectDh(dhDepth, uDhInvMvmProj);

    vec4 historyColor = textureLod(uHistoryColorSampler, prvCoord, 0.0f);
    if (historyColor.rgb == vec3(0.0f))
    {
		// if we don't have any history, use the current color
		// Note: this may break for perfectly black areas
        return currentColor;
    }

    float blendFactor = 0.0f;
    if (prvCoord.x > 0.0f && prvCoord.x < 1.0f
        && prvCoord.y > 0.0f && prvCoord.y < 1.0f)
    {
		// apply TAA if this texel is inside the area
		// tracked by the historical frame
        vec2 velocity = (texCoord - prvCoord) * vec2(uViewWidth, uViewHeight);
        blendFactor = exp(-length(velocity)) * 0.6f + 0.3f;
    }

    vec2 viewInverse = vec2(1.0f / uViewWidth, 1.0f / uViewHeight);
    vec4 neighborClampColor = neighborClamp(currentColor, historyColor, viewInverse);

    vec4 resultColor = mix(currentColor, neighborClampColor, blendFactor);
    if (!uOutputCoverage)
    {
        // keep the current alpha untouched
        resultColor.a = currentColor.a;
    }
    return resultColor;
}

void main()
{
    vec4 currentColor = getCurrentColor(texCoord);
    fragColor = TemporalAntiAlias(currentColor);
}
