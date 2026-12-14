#version 330
// needed for "layout(location = 0)" required as as of MC 26.3
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 vPosition;

layout(location = 0) out vec2 texCoord;

layout (std140) uniform compositeVertUniformBlock
{
    /** MC's depth direction, which may differ from DH's */
    bool uIsMcReverseZDepth;
    bool uDepthIsZeroToPositiveOne;
};

/**
 * Places the full screen quad on MC's far clip plane
 * so it can be depth tested against MC's depth buffer,
 * IE DH is only drawn behind everything MC has rendered.
 */
void main()
{
    // depth buffer value of MC's far plane
    float farDepth = uIsMcReverseZDepth ? 0.0 : 1.0;
    
    // depth buffer -> normalized device coordinates
	float farPlaneZ;
	if (uDepthIsZeroToPositiveOne)
	{
		farPlaneZ = farDepth;
	}
	else
	{
		farPlaneZ = (farDepth * 2.0 - 1.0);
	}
    
    gl_Position = vec4(vPosition, farPlaneZ, 1.0);
    texCoord = vPosition.xy * 0.5 + 0.5;
}
