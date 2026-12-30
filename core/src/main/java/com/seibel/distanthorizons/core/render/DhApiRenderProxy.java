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

package com.seibel.distanthorizons.core.render;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.config.*;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiBlazeTextureWrapper;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiEBeforeRenderDataCacheClearEvent;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.api.internal.SharedApi;
import com.seibel.distanthorizons.core.dataObjects.render.textures.BlockRenderRegistry;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.jar.JarUtils;
import com.seibel.distanthorizons.core.level.IDhClientLevel;
import com.seibel.distanthorizons.core.level.IDhLevel;
import com.seibel.distanthorizons.core.util.RenderUtil;
import com.seibel.distanthorizons.core.world.AbstractDhWorld;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.core.wrapperInterfaces.misc.IDependencySetup;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import com.seibel.distanthorizons.coreapi.DependencyInjection.OverrideInjector;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

/**
 * Used to interact with Distant Horizons' rendering systems.
 *
 * @author James Seibel
 * @version 2023-2-8
 */
public class DhApiRenderProxy implements IDhApiRenderProxy
{
	public static final DhApiRenderProxy INSTANCE = new DhApiRenderProxy();
	
	private static final IMinecraftRenderWrapper MC_RENDER = SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class);
	private static final IDependencySetup DEPENDENCY_SETUP = SingletonInjector.INSTANCE.get(IDependencySetup.class);
	
	private boolean deferTransparentRendering = false;
	@Nullable
	public EDhApiRenderingEngine currentRenderingEngine = null;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	private DhApiRenderProxy() { }
	
	//endregion
	
	
	
	//==============//
	// render cache //
	//==============//
	//region
	
	@Override
	public DhApiResult<Boolean> clearRenderDataCache() { return this.reloadRenderDataCache(true); }
	@Override
	public DhApiResult<Boolean> reloadRenderDataCache() { return this.reloadRenderDataCache(false); }
		
	private DhApiResult<Boolean> reloadRenderDataCache(boolean clearExistingData)
	{
		// make sure this is a valid time to run the method
		AbstractDhWorld world = SharedApi.getAbstractDhWorld();
		if (world == null)
		{
			return DhApiResult.createFail("No world loaded");
		}
		
		
		DhApi.events.fireAllEvents(DhApiEBeforeRenderDataCacheClearEvent.class, new DhApiEBeforeRenderDataCacheClearEvent.EventParam());
		
		// handles both colors and textures
		BlockRenderRegistry.INSTANCE.clear();
		
		// clear the render caches for each level
		Iterable<? extends IDhLevel> loadedLevels = world.getAllLoadedLevels();
		for (IDhLevel level : loadedLevels)
		{
			if (level instanceof IDhClientLevel)
			{
				((IDhClientLevel) level).clearRenderCache(clearExistingData);
			}
		}
		
		return DhApiResult.createSuccess();
	}
	
	//endregion
	
	
	
	//=========//
	// getters //
	//=========//
	//region
	
	@Override 
	public EDhApiRenderingApi getRenderingApi() throws IllegalStateException
	{
		AbstractDhApiRenderDefinition apiDef = OverrideInjector.INSTANCE.get(AbstractDhApiRenderDefinition.class);
		if (apiDef == null)
		{
			// The rendering API hasn't been set up yet
			throw new IllegalStateException("Distant Horizons hasn't finished setup yet. No renderer has been set.");
		}
		
		return apiDef.getRenderApi();
	}
	
	@Override 
	public EDhApiRenderingEngine getRenderingEngine() throws IllegalStateException
	{
		EDhApiRenderingEngine engine = this.currentRenderingEngine;
		if (engine == null)
		{
			// The rendering API hasn't been set up yet
			throw new IllegalStateException("Distant Horizons hasn't finished setup yet. No renderer has been set.");
		}
		
		return engine;
	}
	
	@Override 
	public boolean isNativeRenderer() throws IllegalStateException
	{
		AbstractDhApiRenderDefinition apiDef = OverrideInjector.INSTANCE.get(AbstractDhApiRenderDefinition.class);
		if (apiDef == null)
		{
			// The rendering API hasn't been set up yet
			throw new IllegalStateException("Distant Horizons hasn't finished setup yet. No renderer has been set.");
		}
		
		return apiDef.isNativeRenderer();
	}
	
	@Override
	public EDhApiDepthRange getDepthRange() throws IllegalStateException
	{
		AbstractDhApiRenderDefinition apiDef = OverrideInjector.INSTANCE.get(AbstractDhApiRenderDefinition.class);
		if (apiDef == null)
		{
			// The rendering API hasn't been set up yet
			throw new IllegalStateException("Distant Horizons hasn't finished setup yet. No renderer has been set.");
		}
		
		return apiDef.getDepthRange();
	}
	@Override
	public EDhApiDepthDirection getDepthDirection() throws IllegalStateException
	{
		AbstractDhApiRenderDefinition apiDef = OverrideInjector.INSTANCE.get(AbstractDhApiRenderDefinition.class);
		if (apiDef == null)
		{
			// The rendering API hasn't been set up yet
			throw new IllegalStateException("Distant Horizons hasn't finished setup yet. No renderer has been set.");
		}
		
		return apiDef.getDepthDirection();
	}
	
	//endregion
	
	
	
	//============//
	// render def //
	//============//
	//region
	
	
	@Override
	public CompletableFuture<DhApiResult<String>> setRenderDefinitionOverrideAsync(AbstractDhApiRenderDefinition renderDef, String apiUserDisplayName)
	{
		CompletableFuture<DhApiResult<String>> apiFuture = new CompletableFuture<>();
		
		CompletableFuture<String> setFuture = DEPENDENCY_SETUP.trySetRenderDefinitionAsync(renderDef, EDhApiRenderingEngine.API, apiUserDisplayName);
		setFuture.exceptionally((throwable) ->
		{
			// shouldn't happen, but just in case
			apiFuture.completeExceptionally(throwable);
			return null;
		});
		setFuture.thenAccept((String message) ->
		{
			if (message != null)
			{
				apiFuture.complete(DhApiResult.createFail(message));
			}
			else
			{
				apiFuture.complete(DhApiResult.createSuccess());
			}
		});
		
		return apiFuture;
	}
	@Override
	public CompletableFuture<DhApiResult<String>> clearRenderDefinitionOverrideAsync()
	{
		CompletableFuture<DhApiResult<String>> apiFuture = new CompletableFuture<>();
		
		DEPENDENCY_SETUP.clearRenderDefinitionOverrideAsync()
			.thenAccept((voidObj) ->
			{
				apiFuture.complete(DhApiResult.createSuccess());
			});
		
		return apiFuture;
	}
	
	//endregion
	
	
	
	//=================//
	// texture getters //
	//=================//
	//region
	
	public static int activeOpenGlDhDepthTextureId = -1;
	@Override
	public DhApiResult<Integer> getDhDepthTextureGlId()
	{
		int activeTexture = activeOpenGlDhDepthTextureId;
		return (activeTexture == -1) 
			? DhApiResult.createFail("DH's depth texture hasn't been created and/or bound yet.", -1)
			: DhApiResult.createSuccess(activeTexture);
	}
	
	public static IDhApiBlazeTextureWrapper activeBlazeDhDepthTextureWrapper = null;
	@Override
	public DhApiResult<IDhApiBlazeTextureWrapper> getDhDepthTextureBlazeWrapper()
	{
		IDhApiBlazeTextureWrapper activeTexture = activeBlazeDhDepthTextureWrapper;
		return (activeTexture == null) 
			? DhApiResult.createFail("DH's depth texture hasn't been created and/or bound yet.", null) 
			: DhApiResult.createSuccess(activeTexture);
	}
	
	
	public static int activeOpenGlDhColorTextureId = -1;
	@Override
	public DhApiResult<Integer> getDhColorTextureGlId()
	{
		int activeTexture = activeOpenGlDhColorTextureId;
		return (activeTexture == -1) 
			? DhApiResult.createFail("DH's color texture hasn't been created and/or bound yet.", -1) 
			: DhApiResult.createSuccess(activeTexture);
	}
	
	public static IDhApiBlazeTextureWrapper activeBlazeDhColorTextureWrapper = null;
	@Override
	public DhApiResult<IDhApiBlazeTextureWrapper> getDhColorTextureBlazeWrapper()
	{
		IDhApiBlazeTextureWrapper activeTexture = activeBlazeDhColorTextureWrapper;
		return (activeTexture == null) 
			? DhApiResult.createFail("DH's color texture hasn't been created and/or bound yet.", null) 
			: DhApiResult.createSuccess(activeTexture);
	}
	
	
	
	public static int getDhBlockRatioAtlasTextureGlId = -1;
	@Override
	public DhApiResult<Integer> getDhBlockRatioAtlasTextureGlId()
	{
		int activeTexture = getDhBlockRatioAtlasTextureGlId;
		return (activeTexture == -1)
			? DhApiResult.createFail("DH's block ratio atlas texture hasn't been created and/or bound yet.", -1)
			: DhApiResult.createSuccess(activeTexture);
	}
	
	public static IDhApiBlazeTextureWrapper activeBlazeDhBlockRatioAtlasTextureWrapper = null;
	@Override
	public DhApiResult<IDhApiBlazeTextureWrapper> getDhBlockRatioAtlasTextureBlazeWrapper()
	{
		IDhApiBlazeTextureWrapper activeTexture = activeBlazeDhBlockRatioAtlasTextureWrapper;
		return (activeTexture == null)
			? DhApiResult.createFail("DH's block ratio atlas texture hasn't been created and/or bound yet.", null)
			: DhApiResult.createSuccess(activeTexture);
	}
	
	//endregion
	
	
	
	//======================//
	// Shader compatibility //
	//======================//
	//region
	
	@Override 
	public void setDeferTransparentRendering(boolean deferTransparentRendering) { this.deferTransparentRendering = deferTransparentRendering; }
	@Override 
	public boolean getDeferTransparentRendering() { return this.deferTransparentRendering; }
	
	@Override
	public float getNearClipPlaneDistanceInBlocks(float partialTicks) { return RenderUtil.getNearClipPlaneInBlocks(); }
	
	private static final String TERRAIN_DECODE_SHADER_PATH = "assets/distanthorizons/shaders/include/terrain_decode.glsl";
	/** read once since the file never changes */
	private static String terrainDecodeShaderSource = null;
	@Override
	public String getTerrainDecodeShaderSource(EDhApiTerrainVertexFormat vertexFormat)
	{
		// per-vertex formats don't need decoding
		if (vertexFormat != EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META)
		{
			return null;
		}

		if (terrainDecodeShaderSource == null)
		{
			terrainDecodeShaderSource = JarUtils.convertInputStreamToString(JarUtils.accessFile(TERRAIN_DECODE_SHADER_PATH));
		}
		return terrainDecodeShaderSource;
	}

	//endregion
	
	
	
	//=======================//
	// Manual Render Trigger //
	//=======================//
	//region
	
	@Override
	public void setUseDhRenderInjections(boolean useDhRenderInjections) { ClientApi.INSTANCE.useDhRenderInjectionPoints = useDhRenderInjections; }
	@Override
	public boolean getUseDhRenderInjections() { return ClientApi.INSTANCE.useDhRenderInjectionPoints; }
	
	@Override
	public void renderLodPass(
		DhApiMat4f minecraftModelViewMatrix, DhApiMat4f minecraftProjectionMatrix,
		float partialTickTime,
		IDhApiLevelWrapper clientLevelWrapper,
		boolean deferredLayer
		)
		throws ClassCastException, IllegalArgumentException, NullPointerException
	{
		this.setRenderState(minecraftModelViewMatrix, minecraftProjectionMatrix, partialTickTime, clientLevelWrapper);
		ClientApi.INSTANCE.renderLodsFromApi(deferredLayer);
	}
	
	@Override
	public void renderVanillaFadePass(
		DhApiMat4f minecraftModelViewMatrix, DhApiMat4f minecraftProjectionMatrix,
		float partialTickTime,
		IDhApiLevelWrapper clientLevelWrapper,
		boolean transparentPass
		)
		throws ClassCastException, IllegalArgumentException, NullPointerException
	{
		this.setRenderState(minecraftModelViewMatrix, minecraftProjectionMatrix, partialTickTime, clientLevelWrapper);
		EDhApiMcRenderingFadeMode fadeMode = transparentPass ? EDhApiMcRenderingFadeMode.SINGLE_PASS : EDhApiMcRenderingFadeMode.DOUBLE_PASS;
		ClientApi.INSTANCE.renderFadeFromApi(fadeMode);
	}
	
	private void setRenderState(
		DhApiMat4f minecraftModelViewMatrix, DhApiMat4f minecraftProjectionMatrix,
		float partialTickTime,
		IDhApiLevelWrapper clientLevelWrapper
		)
		throws ClassCastException, IllegalArgumentException, NullPointerException
	{
		// MC Projection
		if (minecraftModelViewMatrix == null)
		{
			throw new NullPointerException("No Minecraft Model View Matrix provided.");
		}
		ClientApi.RENDER_STATE.mcModelViewMatrix.set(minecraftModelViewMatrix);
		
		// MC MVM
		if (minecraftProjectionMatrix == null)
		{
			throw new NullPointerException("No Minecraft Projection matrix provided.");
		}
		ClientApi.RENDER_STATE.mcProjectionMatrix.set(minecraftProjectionMatrix);
		
		// partial ticks
		if (partialTickTime < 0)
		{
			throw new IllegalArgumentException("Partial ticks must be zero or greater.");
		}
		ClientApi.RENDER_STATE.partialTickTime = partialTickTime;
		
		// level
		if (clientLevelWrapper == null)
		{
			throw new NullPointerException("No client level wrapper provided.");
		}
		else if (!(clientLevelWrapper instanceof IClientLevelWrapper))
		{
			throw new ClassCastException("DH expected a level wrapper of type ["+IClientLevelWrapper.class.getSimpleName()+"], but was provided a ["+clientLevelWrapper.getClass().getSimpleName()+"].");
		}
		ClientApi.RENDER_STATE.clientLevelWrapper = (IClientLevelWrapper)clientLevelWrapper;
	}	
	
	//endregion
	
	
	
}
