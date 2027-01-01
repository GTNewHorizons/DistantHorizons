package com.seibel.distanthorizons.common.render.blaze;

#if MC_VER <= MC_1_21_10
public class BlazeDhTerrainRenderer {}

#else

#if MC_VER <= MC_26_2_0
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
#else
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
#endif

#if MC_VER <= MC_26_2_0
import com.mojang.blaze3d.pipeline.RenderPipeline;
#elif MC_VER <= MC_26_3_0
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
#else
import com.mojang.blaze3d.pipeline.RenderPipeline;
#endif

import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiTerrainBufferContainer;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiVertexBufferWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeBufferRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderPassEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3i;
import com.seibel.distanthorizons.api.objects.util.IDhApiReadOnlyList;
import com.seibel.distanthorizons.common.render.blaze.postProcessing.BlazeDhFogRenderer;
import com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPipelineBuilderWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.texture.BlazeBlockTextureAtlas;
import com.seibel.distanthorizons.common.render.blaze.wrappers.texture.BlazeTextureViewWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.texture.BlazeTextureWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.uniform.BlazeLodUniformBufferWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.buffer.BlazeVertexBufferWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.buffer.BlazeModelQuadTable;
import com.seibel.distanthorizons.common.render.blaze.wrappers.uniform.BlazeUniformBufferWrapper;
import com.seibel.distanthorizons.common.wrappers.misc.LightMapWrapper;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.render.DhApiRenderProxy;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.util.RenderUtil;
import com.seibel.distanthorizons.core.util.math.DhVec3d;
import com.seibel.distanthorizons.core.util.math.DhVec3f;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IProfilerWrapper;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiTerrainRenderer;
import com.seibel.distanthorizons.coreapi.DependencyInjection.ApiEventInjector;

/** Renders rendering DH's LOD terrain. */
public class BlazeDhTerrainRenderer implements IDhApiTerrainRenderer
{
	public static final DhLogger LOGGER = new DhLoggerBuilder().build();
	
	private static final GpuDevice GPU_DEVICE = RenderSystem.getDevice();
	private static final CommandEncoder COMMAND_ENCODER = GPU_DEVICE.createCommandEncoder();
	
	public static final BlazeDhTerrainRenderer INSTANCE = new BlazeDhTerrainRenderer();
	
	private static final DhVec3f MODEL_POS = new DhVec3f();
	/** single event object used to reduce GC pressure */
	private static final DhApiBeforeBufferRenderEvent.EventParam BEFORE_BUFFER_RENDER_EVENT_PARAM = new DhApiBeforeBufferRenderEvent.EventParam();
	
	
	private RenderPipeline opaquePipeline;
	private RenderPipeline transparentPipeline;
	private AbstractDhApiRenderDefinition currentRenderDef = null;
	
	private final BlazeUniformBufferWrapper fragUniformBufferWrapper = new BlazeUniformBufferWrapper("fragUniformBlock");
	private final BlazeUniformBufferWrapper vertSharedUniformBufferWrapper = new BlazeUniformBufferWrapper("vertSharedUniformBlock");
	
	/** used for TAA jitter, the 8 represents how many jitter points are available */
	private int frameIndexMod8 = 0;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	private BlazeDhTerrainRenderer() { }
	
	private void tryInit(RenderParam renderEventParam)
	{
		if (this.currentRenderDef != null
			&& this.currentRenderDef.equals(renderEventParam.renderDefinition))
		{
			return;
		}
		this.currentRenderDef = renderEventParam.renderDefinition;
		
		
		
		RenderPipelineBuilderWrapper opaquePipelineBuilder = new RenderPipelineBuilderWrapper();
		RenderPipelineBuilderWrapper translucentPipelineBuilder = new RenderPipelineBuilderWrapper();
		
		// apply shared options to both pipelines
		for (int i = 0; i < 2; i++)
		{
			RenderPipelineBuilderWrapper pipelineBuilder = (i == 0) 
				? opaquePipelineBuilder 
				: translucentPipelineBuilder;
			
			pipelineBuilder.withFaceCulling(true);
			pipelineBuilder.withDepthWrite(true);
			if (this.currentRenderDef.getDepthDirection() == EDhApiDepthDirection.FORWARD_Z)
			{
				pipelineBuilder.withDepthTest(RenderPipelineBuilderWrapper.EDhDepthTest.LESS_OR_EQUAL);
			}
			else
			{
				pipelineBuilder.withDepthTest(RenderPipelineBuilderWrapper.EDhDepthTest.GREATER_OR_EQUAL);
			}
			pipelineBuilder.withColorWrite(true);
			pipelineBuilder.withPolygonMode(RenderPipelineBuilderWrapper.EDhPolygonMode.FILL);
			
			pipelineBuilder.withSampler("uLightMap");
			pipelineBuilder.withSampler("uBlockAtlas");
			pipelineBuilder.withSampler("uQuadRecords");
			pipelineBuilder.withTexelBuffer("uModelQuadTable");

			#if MC_VER <= MC_26_2_0
			// MC 26.1 and older: only 8 bit color formats exist
			// MC 26.2: see BlazeTextureWrapper.createQuadRecords()
			pipelineBuilder.withShaderDefine("DH_RGBA8_FORMATS");
			#endif
			#if MC_VER > MC_26_2_0
			// MC 26.3+ compiles shaders with shaderc
			pipelineBuilder.withShaderDefine("DH_COMPILED_WITH_SHADERC");
			#endif
			
			pipelineBuilder.withVertexShader("terrain/blaze/vert");
			pipelineBuilder.withFragmentShader("terrain/blaze/frag");
			
			pipelineBuilder.withUniformBuffer("vertUniqueUniformBlock");
			pipelineBuilder.withUniformBuffer("vertSharedUniformBlock");
			pipelineBuilder.withUniformBuffer("fragUniformBlock");
			
			pipelineBuilder.withVertexMode(RenderPipelineBuilderWrapper.EDhVertexMode.TRIANGLES);
		}
		
		// opaque
		{
			opaquePipelineBuilder.withName("opaque_terrain");
			opaquePipelineBuilder.withoutBlend();
			this.opaquePipeline = opaquePipelineBuilder.build();
		}
		
		// transparent
		{
			translucentPipelineBuilder.withName("transparent_terrain");
			// TRANSLUCENT = new BlendFunction(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA, SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA);
			translucentPipelineBuilder.withBlend(BlendFunction.TRANSLUCENT);
			this.transparentPipeline = translucentPipelineBuilder.build();
		}
	}
	
	//endregion
	
	
	
	//========//
	// render //
	//========//
	//region
	
	@Override
	public void render(
		DhApiRenderParam apiRenderEventParam, 
		EDhApiTerrainRenderPass renderPass,
		IDhApiReadOnlyList<? extends IDhApiTerrainBufferContainer> bufferContainers)
	{
		RenderParam renderEventParam = (RenderParam)apiRenderEventParam;
		IProfilerWrapper profiler = renderEventParam.profiler;
		boolean opaquePass = (renderPass != EDhApiTerrainRenderPass.TRANSPARENT);
		
		this.tryInit(renderEventParam);
		
		
		
		if (Config.Client.Advanced.Graphics.enableAntiAliasing.get())
		{
			// only advance once per frame (the opaque pass is always rendered first),
			// otherwise each terrain pass would be jittered differently
			// and the jitter sequence would skip indices
			if (renderPass == EDhApiTerrainRenderPass.OPAQUE)
			{
				this.frameIndexMod8++;
				this.frameIndexMod8 %= 8;
			}
		}
		else
		{
			this.frameIndexMod8 = -1;
		}
		
		try(IProfilerWrapper.IProfileBlock terrain_profile = renderEventParam.profiler.push("terrain render"))
		{
			profiler.popPush("vert unique uniforms");
			{
				// create data //
				
				for (int lodIndex = 0; lodIndex < bufferContainers.size(); lodIndex++)
				{
					IDhApiTerrainBufferContainer bufferContainer = bufferContainers.get(lodIndex);
					bufferContainer.getUniformContainer().tryUpload(bufferContainer);
				}
			}
			
			profiler.popPush("vert share uniforms");
			{
				float earthCurveRatio = Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get();
				if (earthCurveRatio < -1.0f || earthCurveRatio > 1.0f)
				{
					earthCurveRatio = /*6371KM*/ 6371000.0f / earthCurveRatio;
				}
				else
				{
					// disable curvature if the config value is between -1 and 1
					earthCurveRatio = 0.0f;
				}
				
				
				// upload data //
				
				int i = Config.Client.Advanced.Debugging.enableWhiteWorld.get() ? 1 : 0;
				
				int camFloorX = (int)Math.floor(renderEventParam.exactCameraPosition.x);
				int camFloorY = (int)Math.floor(renderEventParam.exactCameraPosition.y);
				int camFloorZ = (int)Math.floor(renderEventParam.exactCameraPosition.z);
				
				this.vertSharedUniformBufferWrapper
					.putInt(i) // uIsWhiteWorld
					
					.putFloat((float) renderEventParam.worldYOffset) // uWorldYOffset
					.putFloat(0.01f) // uMircoOffset // 0.01 block offset
					
					.putFloat(earthCurveRatio) // uEarthRadius
					
					.putFloat(this.frameIndexMod8) // uFrameMod8
					.putFloat(BlazeDhMetaRenderer.INSTANCE.dhColorTextureWrapper.getWidth()) // uViewWidth
					.putFloat(BlazeDhMetaRenderer.INSTANCE.dhColorTextureWrapper.getHeight()) // uViewHeight
					
					.putVec3i(
						camFloorX,
						camFloorY,
						camFloorZ) // uCorseCameraPos
					.putVec3f(
						(float) (renderEventParam.exactCameraPosition.x - camFloorX),
						(float) (renderEventParam.exactCameraPosition.y - camFloorY),
						(float) (renderEventParam.exactCameraPosition.z - camFloorZ)) // uFineCameraPos
					.putMat4f(renderEventParam.dhMvmProjMatrix) // uCombinedMatrix
					.finishAndUpload();
			}
			
			profiler.popPush("set frag uniforms");
			{
				// create data //
				
				float dhNearClipDistance = RenderUtil.getNearClipPlaneInBlocks();
				if (!Config.Client.Advanced.Debugging.lodOnlyMode.get())
				{
					// this added value prevents the near clip plane and discard circle from touching, which looks bad
					dhNearClipDistance += 16f;
				}
				
				// transparent LODs are drawn after the fog pass
				boolean applyFog = !opaquePass && renderEventParam.transparentLodsApplyFog;
				
				
				// upload data //
				this.fragUniformBufferWrapper
					.putFloat(dhNearClipDistance) // uClipDistance
					.putFloat(Config.Client.Advanced.Graphics.NoiseTexture.noiseIntensity.get()) // uNoiseIntensity
					.putInt(Config.Client.Advanced.Graphics.NoiseTexture.noiseSteps.get()) // uNoiseSteps
					.putInt(Config.Client.Advanced.Graphics.NoiseTexture.noiseDropoff.get()) // uNoiseDropoff
					.putInt(Config.Client.Advanced.Graphics.Quality.ditherDhFade.get() ? 1 : 0) // uDitherDhRendering
					.putInt(Config.Client.Advanced.Graphics.NoiseTexture.enableNoiseTexture.get() ? 1 : 0) // uNoiseEnabled
					.putInt(applyFog ? 1 : 0) // uApplyFog
				;
				BlazeDhFogRenderer.putFogUniforms(this.fragUniformBufferWrapper, renderEventParam, renderEventParam.fogRenderParam)
					.finishAndUpload()
				;
			}
			
			
			
			// render pass setup
			{
				profiler.popPush("rendering");
				
				ApiEventInjector.INSTANCE.fireAllEvents(DhApiBeforeRenderPassEvent.class, renderEventParam.apiCopy);
				
				// create a render pass
				try (RenderPassWrapper renderPassWrapper = new RenderPassWrapper(
					this::getRenderPassName,
					BlazeDhMetaRenderer.INSTANCE.dhColorTextureWrapper,
					BlazeDhMetaRenderer.INSTANCE.dhDepthTextureWrapper)
				)
				{
					LightMapWrapper lightMapWrapper = (LightMapWrapper) renderEventParam.lightmap;
					BlazeTextureViewWrapper lightmapTextureViewWrapper = lightMapWrapper.getTextureViewWrapper();
					renderPassWrapper.bindTexture("uLightMap", lightmapTextureViewWrapper);
					
					BlazeTextureWrapper blockTextureAtlas = BlazeBlockTextureAtlas.INSTANCE.getTextureWrapper();
					renderPassWrapper.bindTexture("uBlockAtlas", blockTextureAtlas);
					DhApiRenderProxy.activeBlazeDhBlockRatioAtlasTextureWrapper = blockTextureAtlas;
					renderPassWrapper.setTexelBuffer("uModelQuadTable", BlazeModelQuadTable.INSTANCE.getGpuBuffer());
					
					// set pipeline
					renderPassWrapper.setPipeline(opaquePass ? this.opaquePipeline : this.transparentPipeline);
					
					// shared uniforms
					renderPassWrapper.setUniform("fragUniformBlock", this.fragUniformBufferWrapper);
					renderPassWrapper.setUniform("vertSharedUniformBlock", this.vertSharedUniformBufferWrapper);
					
					
					
					for (int lodIndex = 0; lodIndex < bufferContainers.size(); lodIndex++)
					{
						// the containers are sorted near to far, transparent LODs need to be drawn far to near
						// so closer transparent LODs don't depth-cull the ones behind them
						int containerIndex = opaquePass ? lodIndex : (bufferContainers.size() - 1 - lodIndex);
						IDhApiTerrainBufferContainer apiBufferContainer = bufferContainers.get(containerIndex);
						
						BlazeLodUniformBufferWrapper uniformWrapper = (BlazeLodUniformBufferWrapper) apiBufferContainer.getUniformContainer();
						
						boolean columnBuilderDebugEnabled = Config.Client.Advanced.Debugging.ColumnBuilderDebugging.columnBuilderDebugEnable.get();
						if (columnBuilderDebugEnabled)
						{
							if (apiBufferContainer.getDetailLevel() == Config.Client.Advanced.Debugging.ColumnBuilderDebugging.columnBuilderDebugDetailLevel.get()
								&& apiBufferContainer.getLodPosX() == Config.Client.Advanced.Debugging.ColumnBuilderDebugging.columnBuilderDebugXPos.get()
								&& apiBufferContainer.getLodPosZ() == Config.Client.Advanced.Debugging.ColumnBuilderDebugging.columnBuilderDebugZPos.get())
							{
								int breakpoint = 0;
							}
							else
							{
								continue;
							}
						}
						
						renderPassWrapper.setUniform("vertUniqueUniformBlock", uniformWrapper);
						
						
						
						// render each buffer
						IDhApiVertexBufferWrapper[] bufferWrapperList;
						if (!opaquePass)
						{
							bufferWrapperList = apiBufferContainer.getVboTransparentWrappers();
						}
						else
						{
							bufferWrapperList = (renderPass == EDhApiTerrainRenderPass.OPAQUE_WITHOUT_SSAO)
								? apiBufferContainer.getVboWithoutSsaoWrappers() 
								: apiBufferContainer.getVboOpaqueWrappers();
						}
						for (int i = 0; i < bufferWrapperList.length; i++)
						{
							BlazeVertexBufferWrapper bufferWrapper = (BlazeVertexBufferWrapper) bufferWrapperList[i];
							if (bufferWrapper == null // not sure how a buffer could be null here, but this did happen at least once 
								|| !bufferWrapper.uploaded
								|| bufferWrapper.vertexCount == 0)
							{
								continue;
							}
							
							// fire render event
							{
								DhApiVec3i minCornerBlockPos = apiBufferContainer.getMinCornerBlockPos();
								DhVec3d camPos = renderEventParam.exactCameraPosition;
								MODEL_POS.set(
									(float) (minCornerBlockPos.x - camPos.x),
									(float) (minCornerBlockPos.y - camPos.y),
									(float) (minCornerBlockPos.z - camPos.z));
								BEFORE_BUFFER_RENDER_EVENT_PARAM.update(renderEventParam, MODEL_POS);
								ApiEventInjector.INSTANCE.fireAllEvents(DhApiBeforeBufferRenderEvent.class, BEFORE_BUFFER_RENDER_EVENT_PARAM);
								BEFORE_BUFFER_RENDER_EVENT_PARAM.clearLevelReferences();
							}
							
							renderPassWrapper.setIndexBuffer(bufferWrapper.getIndexGpuBuffer());
							renderPassWrapper.bindTexture("uQuadRecords", bufferWrapper.recordTexture);
							
							if (!bufferWrapper.recordTexture.getTexture().isClosed())
							{
								renderPassWrapper.drawIndexed(bufferWrapper.indexCount);
							}
						}
					}
					
				}
			}
		}
	}
	private String getIndexBufferName() { return "distantHorizons:LodIndexBuffer"; }
	private String getRenderPassName() { return "distantHorizons:TerrainRenderer"; }
	
	//endregion
	
	
	
}
#endif