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

package com.seibel.distanthorizons.core.wrapperInterfaces.block;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockColorOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockModelOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockTextureOverrideEvent;
import com.seibel.distanthorizons.core.enums.EDhDirection;
import com.seibel.distanthorizons.core.util.LodUtil;
import org.jetbrains.annotations.Nullable;

import java.awt.*;

/** A Minecraft version independent way of handling Blocks. */
public interface IBlockStateWrapper extends IDhApiBlockStateWrapper
{
	//=========//
	// methods //
	//=========//
	
	String getSerialString();
	
	/**
	 * Returning a value of 0 means the block is completely transparent. <br.
	 * Returning a value of 15 means the block is completely opaque.
	 * 
	 * @see LodUtil#BLOCK_FULLY_OPAQUE
	 * @see LodUtil#BLOCK_FULLY_TRANSPARENT
	 */
	int getOpacity();
	/** 
	 * How many light levels are lost on the way through this block, in the same range as {@link #getOpacity()}. <br>
	 * Leaves can't be seen through in LODs, but light still gets through them.
	 */
	default int getLightOpacity() { return this.getOpacity(); }
	
	/**
	 * @see LodUtil#MAX_MC_LIGHT
	 * @see LodUtil#MIN_MC_LIGHT
	 */
	int getLightEmission();
	
	byte getMaterialId();
	
	boolean isBeaconBlock();
	/** IE a glass block that can affect the beacon beam color */
	boolean isBeaconTintBlock();
	/** 
	 * Returns true for any blocks that allow beacon beams to go through.
	 * IE: glass, stairs, bedrock, chests, end portal frames, carpet, cake 
	 */
	boolean allowsBeaconBeamPassage();
	/** 
	 * The blocks used by a beacon's base
	 * IE Iron, diamond, gold, etc. 
	 */
	boolean isBeaconBaseBlock();
	
	boolean isIceBlock();
	
	/** 
	 * Returns how full a block's liquid is:
	 * 1 (thinnest) to 8 (full), waterlogged blocks are full. 
	 * 0 means it has no liquid. 
	 * 
	 * @see LodUtil#NO_FLUID_AMOUNT
	 * @see LodUtil#MIN_FLUID_AMOUNT
	 * @see LodUtil#MAX_FLUID_AMOUNT
	 */
	int getFluidAmount();
	
	/** Blocks with water in them that aren't fluid blocks (a waterlogged slab) */
	boolean isWaterlogged();
	
	/** Blocks that lie along an axis, like logs */
	boolean isRotatedPillar();
	
	/** Blocks whose shape fills their whole block space */
	boolean isFullBlock();
	
	/** True if this side fully covers the neighbor's face on that side */
	boolean isFaceFull(EDhDirection direction);
	
	/** How far this block's model can shift sideways, in blocks */
	float getMaxHorizontalModelOffset();
	/** How far this block's model can shift down, in blocks */
	float getMaxVerticalModelOffset();
	
	/**
	 * Some blocks don't pull their texture properly (like bamboo).
	 * In those cases it's best to just render their base color.
	 */
	boolean renderTexture();
	/** False for blocks listed in blocksDontRenderModelCsv */
	boolean renderModel();
	/**
	 * some blocks like grass blocks should use their bottom texture to 
	 * prevent incorrectly repeating the side texture on tall LODs. 
	 */
	boolean useBottomTextureForSides();
	/**
	 * Some blocks should be fully rasterized. <br>
	 * Specifically this is done to fix Beacons top face rendering
	 * as a single obsidian block when Iris is present. <br>
	 * (Iris appears to change how unculled faces
	 * are handled with beacons).
	 */
	boolean alwaysRasterizeTexture();
	
	/**
	 * if true this block can have its color overridden
	 * by {@link DhApiBlockColorOverrideEvent}
	 */
	boolean allowApiColorOverride();
	/**
	 * if true this block can have its texture overridden
	 * by {@link DhApiBlockTextureOverrideEvent}
	 */
	boolean allowApiTextureOverride();
	/**
	 * if true this block can have its model overridden
	 * by {@link DhApiBlockModelOverrideEvent}
	 */
	boolean allowApiModelOverride();
	/** null if the API didn't set a pass */
	@Nullable
	EDhApiTerrainRenderPass getRenderPassOverride();
	
	Color getMapColor();
	Color getBeaconTintColor();
	
	/** If false {@link #resolveRenderState} always returns this state, so it doesn't need to be called. */
	default boolean needsRenderResolve() { return false; }
	/**
	 * Blocks whose look depends on their neighbors (IE fences on MC 1.12.2)
	 * get their state again from the LOD data when they're rendered,
	 * so neighbors in other chunks and later changes to them are included. <br>
	 * Only used at the block detail level.
	 *
	 * @return the state to render, this state if nothing changes
	 */
	default IBlockStateWrapper resolveRenderState(ILodBlockLookup lookup, int blockX, int blockY, int blockZ) { return this; }
	
}
