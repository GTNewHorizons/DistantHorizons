/*
 *    This file is part of the Distant Horizons mod
 *    licensed under the GNU LGPL v3 License.
 *
 *    Copyright (C) 2020 James Seibel
 *
 *    This program is free software: you can redistribute it and/or modify
 *    it under the terms of the GNU Lesser General Public License as published by
 *    the Free Software Foundation, version 3.
 *
 *    This program is distributed in the hope that it will be useful,
 *    but WITHOUT ANY WARRANTY; without even the implied warranty of
 *    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *    GNU Lesser General Public License for more details.
 *
 *    You should have received a copy of the GNU Lesser General Public License
 *    along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.seibel.distanthorizons.common.render.blaze.apply;

#if MC_VER <= MC_26_3_0
public class BlazeDhMcCompositeRenderer {}
#else

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;

import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthRange;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.common.render.blaze.BlazeDhMetaRenderer;
import com.seibel.distanthorizons.common.render.blaze.util.BlazePostProcessUtil;
import com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPipelineBuilderWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.texture.BlazeTextureViewWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.uniform.BlazeUniformBufferWrapper;
import com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;

/**
 * Composites DH's color texture into MC's main color texture (MC 26.4+). <br><br>
 *
 * In MC 26.4 the main render pass clears MC's color/depth and renders the sky
 * <i>inside</i> the pass, so anything DH draws before the pass is wiped,
 * and DH can't open its own render pass while MC's is open. <br>
 * To work around that DH renders everything into its own textures
 * before MC's pass starts, then this renderer draws a single
 * full screen quad into MC's pass (similar to how vanilla's sky blit works). <br><br>
 *
 * The quad sits on MC's far clip plane and is depth tested against MC's depth
 * buffer without writing depth, so DH only lands on pixels MC hasn't drawn to (IE the sky)
 * and MC's depth stays untouched for everything rendered afterward. <br><br>
 *
 * DH's far clip fade is also done here (via alpha blending against MC's sky)
 * since MC's color texture doesn't contain the current frame's sky
 * until MC's main pass is running.
 *
 * @see BlazeDhMetaRenderer#copyToMcTexture
 */
public class BlazeDhMcCompositeRenderer
{
	public static final DhLogger LOGGER = new DhLoggerBuilder().build();
	
	public static final BlazeDhMcCompositeRenderer INSTANCE = new BlazeDhMcCompositeRenderer();
	
	private static final String NAME = "distantHorizons:DhMcComposite";
	
	
	/** used when MC's depth buffer is reverse-Z (far plane at depth 0) */
	private RenderPipeline reverseZPipeline;
	/** used when MC's depth buffer is forward-Z (far plane at depth 1) */
	private RenderPipeline forwardZPipeline;
	private GpuBuffer vboGpuBuffer;

	private final BlazeUniformBufferWrapper vertUniformBufferWrapper = new BlazeUniformBufferWrapper("compositeVertUniformBlock");
	private final BlazeUniformBufferWrapper fragUniformBufferWrapper = new BlazeUniformBufferWrapper("compositeFragUniformBlock");

	/** determines which pipeline is used, set in {@link #uploadUniforms} */
	private boolean mcDepthIsReverseZ = true;

	/** only used when compositing with our own render pass */
	private final BlazeTextureViewWrapper mcColorTextureViewWrapper = new BlazeTextureViewWrapper();
	/** only used when compositing with our own render pass */
	private final BlazeTextureViewWrapper mcDepthTextureViewWrapper = new BlazeTextureViewWrapper();
	
	/**
	 * true if DH has rendered this frame and is waiting to be composited into MC. <br>
	 * Prevents compositing stale DH textures if DH didn't render this frame.
	 */
	private boolean compositePending = false;
	
	private boolean farFadeEnabled = false;
	private float farFadeStartDistance = 0.0f;
	private float farFadeEndDistance = 0.0f;
	
	/** true if DH's color texture alpha contains the anti-aliased LOD coverage */
	private boolean useCoverageAlpha = false;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	private BlazeDhMcCompositeRenderer() { }
	
	private void tryInit()
	{
		if (this.reverseZPipeline != null)
		{
			return;
		}

		// The quad is on MC's far plane, so these depth tests
		// only pass where MC's depth is still cleared (IE nothing was drawn)
		this.reverseZPipeline = createPipeline("mc_composite_reverse_z", RenderPipelineBuilderWrapper.EDhDepthTest.GREATER_OR_EQUAL);
		this.forwardZPipeline = createPipeline("mc_composite_forward_z", RenderPipelineBuilderWrapper.EDhDepthTest.LESS_OR_EQUAL);

		this.vboGpuBuffer = BlazePostProcessUtil.createAndUploadScreenVertexData(NAME);
	}
	private static RenderPipeline createPipeline(String name, RenderPipelineBuilderWrapper.EDhDepthTest depthTest)
	{
		RenderPipelineBuilderWrapper pipelineBuilder = new RenderPipelineBuilderWrapper();
		{
			pipelineBuilder.withFaceCulling(false);
			// DH is always behind MC, so DH never needs to write to MC's depth
			pipelineBuilder.withDepthWrite(false);
			pipelineBuilder.withDepthTest(depthTest);
			pipelineBuilder.withColorWrite(true);
			// alpha is the LOD coverage (anti-aliased edges) multiplied by the far fade
			pipelineBuilder.withBlend(BlendFunction.TRANSLUCENT);
			pipelineBuilder.withPolygonMode(RenderPipelineBuilderWrapper.EDhPolygonMode.FILL);
			pipelineBuilder.withName(name);
			
			pipelineBuilder.withVertexShader("composite/blaze/vert");
			pipelineBuilder.withFragmentShader("composite/blaze/frag");
			
			pipelineBuilder.withSampler("uDhColorTexture");
			pipelineBuilder.withSampler("uDhDepthTexture");
			
			pipelineBuilder.withUniformBuffer("compositeVertUniformBlock");
			pipelineBuilder.withUniformBuffer("compositeFragUniformBlock");

			pipelineBuilder.withVertexFormat(BlazePostProcessUtil.createVertexFormat());
			pipelineBuilder.withVertexMode(RenderPipelineBuilderWrapper.EDhVertexMode.TRIANGLE_FAN);
		}
		return pipelineBuilder.build();
	}
	
	//endregion
	
	
	
	//=======//
	// setup //
	//=======//
	//region
	
	/**
	 * Called by the far fade renderer,
	 * the fade itself is applied when compositing.
	 */
	public void enableFarFade(float startDistanceInBlocks, float endDistanceInBlocks)
	{
		this.farFadeEnabled = true;
		this.farFadeStartDistance = startDistanceInBlocks;
		this.farFadeEndDistance = endDistanceInBlocks;
	}
	
	/**
	 * Should be called at the start of each frame (before DH renders)
	 * so DH's textures are only composited if DH rendered this frame.
	 */
	public void clearPending()
	{
		this.compositePending = false;
		this.farFadeEnabled = false;
		this.useCoverageAlpha = false;
	}
	
	/**
	 * Called by the TAA renderer once it has written
	 * the anti-aliased LOD coverage into DH's color texture alpha.
	 */
	public void enableCoverageAlpha() { this.useCoverageAlpha = true; }
	
	/**
	 * Must be called outside any render pass
	 * since uploading uniform data isn't allowed while a render pass is open.
	 */
	public void uploadUniforms(DhApiRenderParam renderParams)
	{
		this.tryInit();
		
		if (BlazeDhMetaRenderer.INSTANCE.dhDepthTextureWrapper.isEmpty()
			|| BlazeDhMetaRenderer.INSTANCE.dhColorTextureWrapper.isEmpty())
		{
			this.clearPending();
			return;
		}
		
		boolean depthIsZeroToOne = (renderParams.renderDefinition.getDepthRange() == EDhApiDepthRange.ZERO_TO_POS_ONE);

		// the quad is placed on MC's far plane,
		// so MC's depth direction is needed (which may differ from DH's)
		this.mcDepthIsReverseZ = (MinecraftRenderWrapper.INSTANCE.getMcDepthDirection() == EDhApiDepthDirection.REVERSE_Z);

		this.vertUniformBufferWrapper
			.putInt(this.mcDepthIsReverseZ ? 1 : 0) // uIsMcReverseZDepth
			.putInt(depthIsZeroToOne ? 1 : 0) // uDepthIsZeroToPositiveOne
			.finishAndUpload();

		this.fragUniformBufferWrapper
			.putMat4f(renderParams.dhInverseMvmProjectionMatrix) // uDhInvMvmProj
			.putFloat(this.farFadeStartDistance) // uStartFadeBlockDistance
			.putFloat(this.farFadeEndDistance) // uEndFadeBlockDistance
			.putInt(this.farFadeEnabled ? 1 : 0) // uFarFadeEnabled
			.putInt((renderParams.renderDefinition.getDepthDirection() == EDhApiDepthDirection.REVERSE_Z) ? 1 : 0) // uIsReverseZDepth
			.putInt(depthIsZeroToOne ? 1 : 0) // uDepthIsZeroToPositiveOne
			.putInt(this.useCoverageAlpha ? 1 : 0) // uUseCoverageAlpha
			.finishAndUpload();
		
		this.useCoverageAlpha = false;
		
		this.farFadeEnabled = false;
		this.compositePending = true;
	}
	
	//endregion
	
	
	
	//========//
	// render //
	//========//
	//region
	
	/**
	 * Draws into MC's currently open render pass.
	 * Does nothing if DH didn't render this frame.
	 */
	public void tryRenderIntoMcRenderPass(RenderPass mcRenderPass)
	{
		if (!this.compositePending)
		{
			return;
		}
		this.compositePending = false;
		
		
		mcRenderPass.pushDebugGroup(() -> NAME);
		try
		{
			// MC owns the pass, so closing the wrapper won't close it
			RenderPassWrapper renderPassWrapper = new RenderPassWrapper(mcRenderPass);
			this.draw(renderPassWrapper);
		}
		finally
		{
			mcRenderPass.popDebugGroup();
		}
	}
	
	/**
	 * Opens a new render pass on MC's main color and depth textures.
	 * Used when MC doesn't have a render pass open we can draw into (IE when OIT is enabled).
	 * Does nothing if DH didn't render this frame.
	 */
	public void tryRenderWithOwnRenderPass()
	{
		if (!this.compositePending)
		{
			return;
		}
		this.compositePending = false;
		
		
		RenderTarget mcRenderTarget = MinecraftRenderWrapper.INSTANCE.getRenderTarget();
		this.mcColorTextureViewWrapper.tryWrap(mcRenderTarget.getColorTexture());
		this.mcDepthTextureViewWrapper.tryWrap(mcRenderTarget.getDepthTexture());
		
		try (RenderPassWrapper renderPassWrapper = new RenderPassWrapper(
			() -> NAME,
			this.mcColorTextureViewWrapper,
			this.mcDepthTextureViewWrapper))
		{
			this.draw(renderPassWrapper);
		}
	}
	
	private void draw(RenderPassWrapper renderPassWrapper)
	{
		renderPassWrapper.bindTexture("uDhColorTexture", BlazeDhMetaRenderer.INSTANCE.dhColorTextureWrapper);
		renderPassWrapper.bindTexture("uDhDepthTexture", BlazeDhMetaRenderer.INSTANCE.dhDepthTextureWrapper);
		
		renderPassWrapper.setUniform("compositeVertUniformBlock", this.vertUniformBufferWrapper);
		renderPassWrapper.setUniform("compositeFragUniformBlock", this.fragUniformBufferWrapper);

		renderPassWrapper.setVertexBuffer(this.vboGpuBuffer);
		renderPassWrapper.setPipeline(this.mcDepthIsReverseZ ? this.reverseZPipeline : this.forwardZPipeline);
		
		renderPassWrapper.draw(4);
	}
	
	//endregion
	
	
	
}
#endif
