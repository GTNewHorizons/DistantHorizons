package com.seibel.distanthorizons.common.render.openGl.terrain;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiShaderProgram;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiTerrainBufferContainer;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiVertexBufferWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.*;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3f;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3i;
import com.seibel.distanthorizons.api.objects.util.IDhApiReadOnlyList;
import com.seibel.distanthorizons.common.render.openGl.GlDhMetaRenderer;
import com.seibel.distanthorizons.common.render.openGl.glObject.GLProxy;
import com.seibel.distanthorizons.common.render.openGl.glObject.buffer.GLVertexBuffer;
import com.seibel.distanthorizons.common.render.openGl.glObject.shader.GlShaderProgram;
import com.seibel.distanthorizons.common.render.openGl.glObject.vertexAttribute.GlAbstractVertexAttribute;
import com.seibel.distanthorizons.common.render.openGl.glObject.vertexAttribute.GlVertexAttributePostGL43;
import com.seibel.distanthorizons.common.render.openGl.glObject.vertexAttribute.GlVertexAttributePreGL43;
import com.seibel.distanthorizons.common.render.openGl.glObject.vertexAttribute.GlVertexPointer;
import com.seibel.distanthorizons.common.render.openGl.postProcessing.fog.GlDhFogUniforms;
import com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftGLWrapper;
import com.seibel.distanthorizons.common.wrappers.misc.LightMapWrapper;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodQuadBuilder;
import com.seibel.distanthorizons.core.dependencyInjection.ModAccessorInjector;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.util.RenderUtil;
import com.seibel.distanthorizons.core.util.math.DhMat4f;
import com.seibel.distanthorizons.core.util.math.DhVec3d;
import com.seibel.distanthorizons.core.util.math.DhVec3f;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.modAccessor.IIrisAccessor;
import com.seibel.distanthorizons.coreapi.DependencyInjection.ApiEventInjector;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import java.util.HashMap;

import static com.seibel.distanthorizons.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * Handles rendering the normal LOD terrain.
 * @see LodQuadBuilder
 */
public class GlDhTerrainShaderProgram extends GlShaderProgram implements IDhApiShaderProgram
{
	public static final DhLogger LOGGER = new DhLoggerBuilder()
		.fileLevelConfig(Config.Common.Logging.logRendererEventToFile)
		.build();
	
	private static final IMinecraftRenderWrapper MC_RENDER = SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class);
	private static final MinecraftGLWrapper GLMC = MinecraftGLWrapper.INSTANCE;
	private static final IIrisAccessor IRIS_ACCESSOR = ModAccessorInjector.INSTANCE.get(IIrisAccessor.class);
	
	/** texture unit quad records are bound to */
	public static final int GL_RECORD_BOUND_INDEX = 4;
	
	private static final DhVec3f MODEL_POS = new DhVec3f();
	/** single event object used to reduce GC pressure */
	private static final DhApiBeforeBufferRenderEvent.EventParam BEFORE_BUFFER_RENDER_EVENT_PARAM = new DhApiBeforeBufferRenderEvent.EventParam();
	
	
	
	private boolean init = false;
	
	/** one for each vertex format, see {@link EDhApiTerrainVertexFormat} */
	private final HashMap<EDhApiTerrainVertexFormat, GlAbstractVertexAttribute> noOffsetVaoByVertexFormat = new HashMap<>();
	
	/** quad records have no vertex attributes */
	private int recordVao;
	/** set from the render parameters each frame */
	private EDhApiTerrainVertexFormat vertexFormat = EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE;
	
	/** used for TAA jitter, the 8 represents how many jitter points are available */
	private int frameIndexMod8 = 0;
	
	
	
	// uniforms //
	//region 
	
	public int uCombinedMatrix = -1;
	public int uModelOffset = -1;
	public int uWorldYOffset = -1;
	
	public int uMircoOffset = -1;
	public int uEarthRadius = -1;
	
	public int uFrameMod8 = -1;
	public int uViewWidth = -1;
	public int uViewHeight = -1;
	
	public int uLightMap = -1;
	public int uBlockAtlas = -1;
	public int uQuadRecords = -1;
	public int uModelQuadTable = -1;
	
	// fragment shader uniforms
	public int uClipDistance = -1;
	public int uDitherDhRendering = -1;
	
	// Noise Uniforms
	public int uNoiseEnabled = -1;
	public int uNoiseSteps = -1;
	public int uNoiseIntensity = -1;
	public int uNoiseDropoff = -1;
	
	// Fog Uniforms
	public int uApplyFog = -1;
	private GlDhFogUniforms fogUniforms;
	
	// Debug Uniform
	public int uIsWhiteWorld = -1;
	
	//endregion
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	public GlDhTerrainShaderProgram()
	{
		super(
			"assets/distanthorizons/shaders/terrain/gl/vert.vert",
			"assets/distanthorizons/shaders/terrain/gl/frag.frag",
			new String[]{}
		);
	}
	
	public void tryInit()
	{
		if (this.init)
		{
			return;
		}
		
		
		this.uCombinedMatrix = this.getUniformLocation("uCombinedMatrix");
		this.uModelOffset = this.getUniformLocation("uModelOffset");
		this.uWorldYOffset = this.getUniformLocation("uWorldYOffset");
		this.uDitherDhRendering = this.getUniformLocation("uDitherDhRendering");
		this.uMircoOffset = this.getUniformLocation("uMircoOffset");
		this.uEarthRadius = this.getUniformLocation("uEarthRadius");
		
		this.uFrameMod8 = this.getUniformLocation("uFrameMod8");
		this.uViewWidth = this.getUniformLocation("uViewWidth");
		this.uViewHeight = this.getUniformLocation("uViewHeight");
		
		this.uLightMap = this.getUniformLocation("uLightMap");
		this.uBlockAtlas = this.getUniformLocation("uBlockAtlas");
		this.uQuadRecords = this.getUniformLocation("uQuadRecords");
		this.uModelQuadTable = this.getUniformLocation("uModelQuadTable");
		
		// Fog/Clip Uniforms
		this.uClipDistance = this.getUniformLocation("uClipDistance");
		
		// Noise Uniforms
		this.uNoiseEnabled = this.getUniformLocation("uNoiseEnabled");
		this.uNoiseSteps = this.getUniformLocation("uNoiseSteps");
		this.uNoiseIntensity = this.getUniformLocation("uNoiseIntensity");
		this.uNoiseDropoff = this.getUniformLocation("uNoiseDropoff");
		
		// Fog Uniforms
		this.uApplyFog = this.getUniformLocation("uApplyFog");
		this.fogUniforms = new GlDhFogUniforms(this);
		
		// Debug Uniform
		this.uIsWhiteWorld = this.getUniformLocation("uIsWhiteWorld");
		
		
		// generate the VAOs for all non-indexed vertex formats
		for (EDhApiTerrainVertexFormat format : EDhApiTerrainVertexFormat.values())
		{
			if (!format.indexed)
			{
				this.noOffsetVaoByVertexFormat.put(format, createVao(format));
			}
		}
		
		this.recordVao = LWJGL.glGenVertexArrays();
		
		this.init = true;
	}
	private static GlAbstractVertexAttribute createVao(EDhApiTerrainVertexFormat vertexFormat)
	{
		GlAbstractVertexAttribute vao = GLProxy.getInstance().vertexAttributeBufferBindingSupported
			? new GlVertexAttributePostGL43() // also binds AbstractVertexAttribute
			: new GlVertexAttributePreGL43(); // also binds AbstractVertexAttribute
		vao.bind();
		
		
		if (vertexFormat == EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE)
		{
			// short: x, y, z, meta
			//      meta: byte skylight, byte blocklight, byte microOffset
			vao.setVertexAttribute(0, 0, GlVertexPointer.addUnsignedShortsPointer(4, false, true));
			// byte: r, g, b, a
			vao.setVertexAttribute(0, 1, GlVertexPointer.addUnsignedBytesPointer(4, true, false));
			// byte: iris material ID, normal index, 2 spacers
			vao.setVertexAttribute(0, 2, GlVertexPointer.addUnsignedBytesPointer(4, true, true));
		}
		else if (vertexFormat == EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET)
		{
			// short: x, y, z, meta
			//      meta: byte skylight, byte blocklight, byte microOffset
			vao.setVertexAttribute(0, 0, GlVertexPointer.addUnsignedShortsPointer(4, false, true));
			// byte: r, g, b, a
			vao.setVertexAttribute(0, 1, GlVertexPointer.addUnsignedBytesPointer(4, true, false));
			// byte: iris material ID, normal index, texture tile ID (2 bytes)
			vao.setVertexAttribute(0, 2, GlVertexPointer.addUnsignedBytesPointer(4, true, true));
			// byte: sub-block offset x, y, z (256ths of a block), flags
			vao.setVertexAttribute(0, 3, GlVertexPointer.addUnsignedBytesPointer(4, false, true));
			// byte: u, v, normal (2 bytes)
			vao.setVertexAttribute(0, 4, GlVertexPointer.addUnsignedBytesPointer(4, false, true));
		}
		else
		{
			// shouldn't happen, but just in case
			throw new UnsupportedOperationException("VAO creation not implemented for vertex format ["+vertexFormat.name()+"].");
		}
		
		
		try
		{
			vao.completeAndCheck(vertexFormat.bytesPerVertex);
		}
		catch (RuntimeException e)
		{
			LOGGER.fatal("Failed to create VAO for vertex format ["+vertexFormat.name()+"]", e);
			throw e;
		}
		
		// unbinding here is necessary to fix an issue when running on Legacy GL
		vao.unbind();
		return vao;
	}
	
	//endregion
	
	
	
	//=============//
	// API methods //
	//=============//
	//region
	
	@Override
	public void bind()
	{
		this.tryInit();
		super.bind();
		if (this.usesQuadRecords())
		{
			LWJGL.glBindVertexArray(this.recordVao);
		}
		else
		{
			GlAbstractVertexAttribute vao = this.noOffsetVaoByVertexFormat.get(this.vertexFormat);
			vao.bind();
		}
	}
	@Override
	public void unbind()
	{
		super.unbind();
		if (this.usesQuadRecords())
		{
			LWJGL.glBindVertexArray(0);
		}
		else
		{
			GlAbstractVertexAttribute vao = this.noOffsetVaoByVertexFormat.get(this.vertexFormat);
			vao.unbind();
		}
	}
	
	private boolean usesQuadRecords() 
	{ return this.vertexFormat == EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META; }
	
	@Override
	public void free()
	{
		for (EDhApiTerrainVertexFormat format : this.noOffsetVaoByVertexFormat.keySet())
		{
			this.noOffsetVaoByVertexFormat.get(format).free();
		}
		
		LWJGL.glDeleteVertexArrays(this.recordVao);
		super.free();
	}
	
	@Override
	public void bindVertexBuffer(int vbo)
	{
		// quad records are bound in render()
		if (!this.usesQuadRecords())
		{
			GlAbstractVertexAttribute vao = this.noOffsetVaoByVertexFormat.get(this.vertexFormat);
			vao.bindBufferToAllBindingPoints(vbo);
		}
	}
	
	@Override
	public void fillUniformData(DhApiRenderParam renderParameters)
	{
		this.vertexFormat = renderParameters.renderDefinition.getTerrainVertexFormat();
		
		DhMat4f combinedMatrix = new DhMat4f(renderParameters.dhProjectionMatrix);
		combinedMatrix.multiply(renderParameters.dhModelViewMatrix);
		
		super.bind();
		
		// uniforms
		this.setUniform(this.uCombinedMatrix, combinedMatrix);
		this.setUniform(this.uMircoOffset, 0.01f); // 0.01 block offset
		
		this.setUniform(this.uLightMap, LightMapWrapper.GL_DH_BOUND_INDEX);
		this.setUniform(this.uQuadRecords, GL_RECORD_BOUND_INDEX);
		this.setUniform(this.uModelQuadTable, GlModelQuadTable.GL_BOUND_INDEX);
		
		boolean texturedLodsEnabled = Config.Client.Advanced.Graphics.Texture.enableTexturedLods.get();
		if (texturedLodsEnabled)
		{
			this.setUniform(this.uBlockAtlas, GlBlockTextureAtlas.GL_BOUND_INDEX);
		}
		
		this.setUniform(this.uWorldYOffset, (float) renderParameters.worldYOffset);
		
		this.setUniform(this.uDitherDhRendering, Config.Client.Advanced.Graphics.Quality.ditherDhFade.get());
		
		float curveRatio = Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get();
		if (curveRatio < -1.0f || curveRatio > 1.0f)
		{
			curveRatio = /*6371KM*/ 6371000.0f / curveRatio;
		}
		else
		{
			// disable curvature if the config value is between -1 and 1
			curveRatio = 0.0f;
		}
		this.setUniform(this.uEarthRadius, curveRatio);
		
		
		if (Config.Client.Advanced.Graphics.enableAntiAliasing.get()
			&&
			(
				IRIS_ACCESSOR == null
				|| !IRIS_ACCESSOR.isShaderPackInUse()
			)
		)
		{
			this.frameIndexMod8++;
			this.frameIndexMod8 %= 8;
		}
		else
		{
			this.frameIndexMod8 = -1;
		}
		this.setUniform(this.uFrameMod8, (float)this.frameIndexMod8);
		
		int width = MC_RENDER.getTargetFramebufferViewportWidth();
		int height = MC_RENDER.getTargetFramebufferViewportHeight();
		this.setUniform(this.uViewWidth, (float) width);
		this.setUniform(this.uViewHeight, (float) height);
		
		// Noise Uniforms
		this.setUniform(this.uNoiseEnabled, Config.Client.Advanced.Graphics.NoiseTexture.enableNoiseTexture.get());
		this.setUniform(this.uNoiseSteps, Config.Client.Advanced.Graphics.NoiseTexture.noiseSteps.get());
		this.setUniform(this.uNoiseIntensity, Config.Client.Advanced.Graphics.NoiseTexture.noiseIntensity.get());
		this.setUniform(this.uNoiseDropoff, Config.Client.Advanced.Graphics.NoiseTexture.noiseDropoff.get());
		
		// Debug
		this.setUniform(this.uIsWhiteWorld, Config.Client.Advanced.Debugging.enableWhiteWorld.get());
		
		// Clip Uniform
		float dhNearClipDistance = RenderUtil.getNearClipPlaneInBlocks();
		if (!Config.Client.Advanced.Debugging.lodOnlyMode.get())
		{
			// this added value prevents the near clip plane and discard circle from touching, which looks bad
			dhNearClipDistance += 16f;
		}
		this.setUniform(this.uClipDistance, dhNearClipDistance);
	}
	
	@Override
	public void setModelOffsetPos(DhApiVec3f modelOffsetPos) { this.setUniform(this.uModelOffset, new DhVec3f(modelOffsetPos)); }
	
	@Override
	public int getId() { return this.id; }
	
	/** The base DH render program should always render */
	@Override
	public boolean overrideThisFrame() { return true; }
	
	//endregion
	
	
	
	//===========//
	// rendering //
	//===========//
	//region
	
	public void render(
		RenderParam renderEventParam, EDhApiTerrainRenderPass renderPass,
		IDhApiReadOnlyList<? extends IDhApiTerrainBufferContainer> bufferContainers)
	{
		boolean opaquePass = (renderPass != EDhApiTerrainRenderPass.TRANSPARENT);
		
		// transparent LODs are drawn after the fog pass
		boolean applyFog = !opaquePass && renderEventParam.transparentLodsApplyFog;
		super.bind();
		this.setUniform(this.uApplyFog, applyFog);
		if (applyFog)
		{
			this.fogUniforms.setUniforms(renderEventParam, renderEventParam.fogRenderParam);
		}
		
		//=======================//
		// debug wireframe setup //
		//=======================//
		
		boolean renderWireframe = Config.Client.Advanced.Debugging.renderWireframe.get();
		if (renderWireframe)
		{
			LWJGL.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
			GLMC.disableFaceCulling();
		}
		else
		{
			LWJGL.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
			GLMC.enableFaceCulling();
		}
		
		if (!opaquePass)
		{
			GLMC.enableBlend();
			GLMC.enableDepthTest();
			LWJGL.glBlendEquation(GL14.GL_FUNC_ADD);
			GLMC.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
		}
		else
		{
			GLMC.disableBlend();
		}
		
		// needs to be explicitly called since Iris may disable color rendering and not re-enable it
		// when boats are rendered in the scene (due to rendering out water inside the boat)
		LWJGL.glColorMask(true, true, true, true);
		
		// needs to be triggered after DH attempts to set the GL state so that Iris 
		// can override it as needed
		ApiEventInjector.INSTANCE.fireAllEvents(DhApiBeforeRenderPassEvent.class, renderEventParam.apiCopy);
		
		
		
		//===========//
		// rendering //
		//===========//
		
		if (IRIS_ACCESSOR != null)
		{
			// done to fix a bug with Iris where face culling isn't properly set or reverted in the MC state manager
			// which causes Sodium to render some water chunks with their normals inverted
			// https://github.com/IrisShaders/Iris/issues/2582
			// https://github.com/IrisShaders/Iris/blob/1.21.9/common/src/main/java/net/irisshaders/iris/compat/dh/LodRendererEvents.java#L346
			GLMC.enableFaceCulling();
		}

		// bound per pass since uploads can recreate it
		GlModelQuadTable.INSTANCE.bind();
		// from the render definition, the frame's shader program may not be DH's
		boolean bindQuadRecords = (renderEventParam.renderDefinition.getTerrainVertexFormat() == EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META);
		
		
		if (bufferContainers != null)
		{
			for (int lodIndex = 0; lodIndex < bufferContainers.size(); lodIndex++)
			{
				// the containers are sorted near to far, transparent LODs need to be drawn far to near
				// so closer transparent LODs don't depth-cull the ones behind them
				int containerIndex = opaquePass ? lodIndex : (bufferContainers.size() - 1 - lodIndex);
				IDhApiTerrainBufferContainer apiBufferContainer = bufferContainers.get(containerIndex);
				
				// set uniforms and fire events
				{
					DhApiVec3i minCornerBlockPos = apiBufferContainer.getMinCornerBlockPos();
					DhVec3d camPos = renderEventParam.exactCameraPosition;
					MODEL_POS.set(
						(float) (minCornerBlockPos.x - camPos.x),
						(float) (minCornerBlockPos.y - camPos.y),
						(float) (minCornerBlockPos.z - camPos.z));
					BEFORE_BUFFER_RENDER_EVENT_PARAM.update(renderEventParam, MODEL_POS);
					
					GlDhMetaRenderer.INSTANCE.shaderProgramForThisFrame.bind();
					GlDhMetaRenderer.INSTANCE.shaderProgramForThisFrame.setModelOffsetPos(MODEL_POS);
					
					ApiEventInjector.INSTANCE.fireAllEvents(DhApiBeforeBufferRenderEvent.class, BEFORE_BUFFER_RENDER_EVENT_PARAM);
					BEFORE_BUFFER_RENDER_EVENT_PARAM.clearLevelReferences();
				}
				
				IDhApiVertexBufferWrapper[] vertexBuffers;
				if (!opaquePass)
				{
					vertexBuffers = apiBufferContainer.getVboTransparentWrappers();
				}
				else
				{
					vertexBuffers = (renderPass == EDhApiTerrainRenderPass.OPAQUE_WITHOUT_SSAO)
						? apiBufferContainer.getVboWithoutSsaoWrappers() 
						: apiBufferContainer.getVboOpaqueWrappers();
				}
				for (int vboIndex = 0; vboIndex < vertexBuffers.length; vboIndex++)
				{
					GLVertexBuffer vbo = (GLVertexBuffer) vertexBuffers[vboIndex];
					if (vbo == null)
					{
						continue;
					}
					
					
					// for lock information please view the lock's javadocs
					long vboReadStamp = vbo.renderStampLock.readLock();
					long iboReadStamp = vbo.getQuadIBO().renderStampLock.readLock();
					try
					{
						// don't render empty sections
						if (vbo.getVertexCount() == 0)
						{
							continue;
						}
						
						// don't render deleted VBOs (this will crash the driver/game)
						if (vbo.getId() == 0
							|| vbo.getQuadIBO().getId() == 0)
						{
							continue;
						}
						
						// 4 vertices per face, but 6 indices (IE 2 triangles) per face, aka need to multiply by 1.5
						int indexCount = (int) (vbo.getVertexCount() * 1.5);
						
						vbo.bind();
						vbo.getQuadIBO().bind();
						
						GlDhMetaRenderer.INSTANCE.shaderProgramForThisFrame.bindVertexBuffer(vbo.getId());
						if (bindQuadRecords)
						{
							LWJGL.glActiveTexture(GL13.GL_TEXTURE0 + GL_RECORD_BOUND_INDEX);
							LWJGL.glBindTexture(GL11.GL_TEXTURE_2D, vbo.getRecordTextureId());
						}
						LWJGL.glDrawElements(
							GL11.GL_TRIANGLES,
							indexCount,
							vbo.getQuadIBO().getGlType(), 0);
						
						vbo.unbind();
						vbo.getQuadIBO().unbind();
					}
					finally
					{
						vbo.renderStampLock.unlock(vboReadStamp);
						vbo.getQuadIBO().renderStampLock.unlock(iboReadStamp);
					}
				}
			}
		}

		GlModelQuadTable.INSTANCE.unbind();
		if (bindQuadRecords)
		{
			GLMC.glActiveTexture(GL13.GL_TEXTURE0 + GL_RECORD_BOUND_INDEX);
			GLMC.glBindTexture(0);
			GLMC.glActiveTexture(GL13.GL_TEXTURE0);
		}
		
		
		
		//=========================//
		// debug wireframe cleanup //
		//=========================//
		
		if (renderWireframe)
		{
			// default back to GL_FILL since all other rendering uses it 
			LWJGL.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
			GLMC.enableFaceCulling();
		}
		
		// Restore GL states that 1.12.2 vanilla expects
		#if MC_VER <= MC_1_12_2
		if (!opaquePass)
		{
			GLMC.disableBlend();
			GLMC.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
		}
		#endif
	}
	
	//endregion
	
	
	
}