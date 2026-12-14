package com.seibel.distanthorizons.common.render.blaze;

#if MC_VER <= MC_1_21_10
public class BlazeDhMetaRenderer {}

#else

import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiAfterColorDepthTextureCreatedEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiTextureCreatedParam;
import com.seibel.distanthorizons.common.render.blaze.apply.BlazeDhCopyRenderer;
import com.seibel.distanthorizons.common.render.blaze.wrappers.texture.BlazeTextureViewWrapper;
import com.seibel.distanthorizons.common.render.blaze.wrappers.texture.BlazeTextureWrapper;
import com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.render.DhApiRenderProxy;
import com.seibel.distanthorizons.coreapi.util.ColorUtil;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiMetaRenderer;
import com.seibel.distanthorizons.coreapi.DependencyInjection.ApiEventInjector;

#if MC_VER <= MC_26_3_0
#else
import com.mojang.blaze3d.systems.RenderSystem;
import com.seibel.distanthorizons.common.render.blaze.apply.BlazeDhMcCompositeRenderer;
import com.seibel.distanthorizons.common.render.blaze.wrappers.RenderPassWrapper;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import org.joml.Vector4f;
#endif

import java.awt.*;

public class BlazeDhMetaRenderer implements IDhApiMetaRenderer
{
	public static final BlazeDhMetaRenderer INSTANCE = new BlazeDhMetaRenderer();
	
	private static final IMinecraftRenderWrapper MC_RENDER = SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class);
	
	
	public final BlazeTextureWrapper dhDepthTextureWrapper = BlazeTextureWrapper.createDepth("DhDepthTexture");
	public final BlazeTextureWrapper dhColorTextureWrapper = BlazeTextureWrapper.createColor("DhColorTexture");
	public final BlazeTextureViewWrapper mcColorTextureWrapper = new BlazeTextureViewWrapper();
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	private BlazeDhMetaRenderer() { }
	
	//endregion
	
	
	
	//=================//
	// pre/post render //
	//=================//
	//region
	
	@Override
	public void runRenderPassSetup(DhApiRenderParam renderParams)
	{
		int oldWidth = this.dhDepthTextureWrapper.getWidth();
		int oldHeight = this.dhDepthTextureWrapper.getHeight();
		
		boolean texturesChanged = false;
		texturesChanged = this.dhDepthTextureWrapper.tryCreateOrResizeToScreenSize() | texturesChanged;
		texturesChanged = this.dhColorTextureWrapper.tryCreateOrResizeToScreenSize() | texturesChanged;
		
		DhApiRenderProxy.activeBlazeDhDepthTextureWrapper = this.dhDepthTextureWrapper;
		DhApiRenderProxy.activeBlazeDhColorTextureWrapper = this.dhColorTextureWrapper;
		
		if (texturesChanged)
		{
			int newTextureWidth = MC_RENDER.getTargetFramebufferViewportWidth();
			int newTextureHeight = MC_RENDER.getTargetFramebufferViewportHeight();
			
			DhApiTextureCreatedParam textureCreatedParam = new DhApiTextureCreatedParam(
				oldWidth, oldHeight,
				newTextureWidth, newTextureHeight
			);
			ApiEventInjector.INSTANCE.fireAllEvents(DhApiAfterColorDepthTextureCreatedEvent.class, textureCreatedParam);
		}
	}
	
	@Override
	public void runRenderPassCleanup(DhApiRenderParam renderParams)
	{
		BlazeDhCrosshairDepthReader.INSTANCE.tryRead(this.dhDepthTextureWrapper, renderParams);
	}
	
	@Override
	public void copyToMcTexture(DhApiRenderParam renderParams)
	{
		#if MC_VER <= MC_26_3_0
		this.mcColorTextureWrapper.tryWrap(MinecraftRenderWrapper.INSTANCE.getRenderTarget().getColorTexture());
		BlazeDhCopyRenderer.INSTANCE.render(this.dhColorTextureWrapper, this.mcColorTextureWrapper);
		#else
		// MC 26.4 clears its color/depth and renders the sky inside its main render pass,
		// so DH has to be composited into that pass later
		// (see MixinLevelRenderer and BlazeDhMcCompositeRenderer)
		BlazeDhMcCompositeRenderer.INSTANCE.uploadUniforms(renderParams);
		#endif
	}
	
	//endregion
	
	
	
	//================//
	// clear textures //
	//================//
	//region
	
	#if MC_VER > MC_26_3_0
	private void renderMcSky()
	{
		LevelRenderState levelRenderState = MinecraftRenderWrapper.INSTANCE.getLevelRenderState();
		CameraRenderState cameraRenderState = levelRenderState.cameraRenderState;
		Vector4f fogColor = cameraRenderState.fogData.color;
		this.dhColorTextureWrapper.clearColor(ColorUtil.argbToInt(fogColor.w, fogColor.x, fogColor.y, fogColor.z));

		// same checks as LevelRenderer.shouldRenderSky()
		if (cameraRenderState.fogData.shouldCreateBossFog
			|| cameraRenderState.fogType == FogType.POWDER_SNOW
			|| cameraRenderState.fogType == FogType.LAVA
			|| cameraRenderState.entityRenderState.doesMobEffectBlockSky
			|| levelRenderState.skyRenderState.skybox == DimensionType.Skybox.NONE)
		{
			return;
		}

		SkyRenderer skyRenderer = MinecraftRenderWrapper.INSTANCE.getSkyRenderer();
		skyRenderer.prepare(levelRenderState.skyRenderState);
		try (RenderPassWrapper renderPassWrapper = new RenderPassWrapper(
			this::getSkyRenderPassName,
			this.dhColorTextureWrapper,
			this.dhDepthTextureWrapper))
		{
			RenderSystem.bindDefaultUniforms(renderPassWrapper.getRenderPass());
			skyRenderer.render(levelRenderState.skyRenderState, renderPassWrapper.getRenderPass(), fogColor);
		}
	}
	private String getSkyRenderPassName() { return "distantHorizons:McSkyRenderer"; }
	#endif

	@Override
	public void clearDhDepthAndColorTextures(DhApiRenderParam renderParams)
	{
		this.dhDepthTextureWrapper.clearDepth(renderParams.renderDefinition.getDepthDirection().farDepth);
		
		#if MC_VER > MC_26_3_0
		// MC 26.4 draws its sky after DH renders
		this.renderMcSky();
		#else
		Color color = MC_RENDER.getSkyColor();
		
		this.dhColorTextureWrapper.clearColor(
			// alpha of 0 done as a check to make sure DH is only applied to MC's framebuffer
			// where DH pixels were drawn
			ColorUtil.argbToInt(
				0,
				color.getRed(),
				color.getGreen(),
				color.getBlue()
			)
		);
		#endif
	}
	
	//endregion
	
	
	
}
#endif