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

package com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding;

import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dataObjects.render.ColumnRenderSource;
import com.seibel.distanthorizons.core.dataObjects.render.textures.DhBlockModelQuad;
import com.seibel.distanthorizons.core.enums.EDhDirection;
import com.seibel.distanthorizons.core.util.LodUtil;
import org.jetbrains.annotations.Nullable;

/**
 * Represents a render-able quad. <br><br>
 *
 * Horizontal positions and widths (X and Z) are in LOD column units 
 * (aka 1 width = 1 data source column) 
 * relative to the render section's min corner (0 - 64, see {@link ColumnRenderSource#WIDTH}),
 * vertical positions and heights (Y) are in blocks.
 */
public final class BufferQuad
{
	/**
	 * The maximum number of blocks wide a quad can be. <br><br>
	 *
	 * This could be increased beyond 2048, for use with
	 * extremely low detail levels if the need arises.
	 *
	 * @see BufferQuad#getMaxMergeWidth(byte)
	 */
	public static final int NORMAL_MAX_QUAD_BLOCK_WIDTH = 2048;
	/**
	 * The maximum number of blocks wide a quad can be
	 * when {@link Config.Client.Advanced.Graphics.Experimental#earthCurveRatio earthCurveRatio}
	 * is enabled.
	 *
	 * @see BufferQuad#getMaxMergeWidth(byte)
	 */
	public static final int MAX_QUAD_BLOCK_WIDTH_FOR_EARTH_CURVATURE = LodUtil.CHUNK_WIDTH;
	
	
	/** in column units */
	public short colX;
	/** in blocks */
	public short blockY;
	/** in column units */
	public short colZ;
	
	/** in column units */
	public short widthEastWest;
	/** This is both North/South and Up/Down since the merging logic is the same either way. */
	public short widthNorthSouthOrHeight;
	
	public int color;
	/** {@link com.seibel.distanthorizons.core.dataObjects.render.textures.BlockRenderRegistry} tile id, 0 = flat color */
	public short textureTileId;
	/** used by the Iris shader mod to determine how each LOD should be rendered */
	public byte irisBlockMaterialId;
	/** the render definition's block ID */
	public int blockId;
	
	public byte skyLight;
	public byte blockLight;
	public EDhDirection direction;
	
	public boolean hasError = false;
	/** How far each top corner is lowered, see {@link FluidSurfaceUtil} */
	public short topDrops;
	/** Box face with model uvs */
	public boolean usesModelUv;
	/** null for box faces */
	@Nullable
	public DhBlockModelQuad modelQuad;
	/** how far the model is shifted, in {@link DhBlockModelQuad#CORNER_UNITS_PER_BLOCK} */
	public int modelOffsetX256;
	public int modelOffsetY256;
	public int modelOffsetZ256;
	/** flat models less than 1/16 from a side */
	public boolean isFlatNearSide;
	
	// Pre-computed sort keys to avoid recomputing on every comparison
	// Slight increase in memory for reduction in cpu usage
	public long sortKeyEastWest;
	public long sortKeyNorthSouth;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	public BufferQuad() {}
	
	public void set(short colX, short blockY, short colZ, short widthEastWest, short widthNorthSouthOrHeight,
		int color, short textureTileId, byte irisBlockMaterialId, int blockId, byte skylight, byte blockLight,
		EDhDirection direction)
	{
		if (widthEastWest == 0 || widthNorthSouthOrHeight == 0)
		{
			throw new IllegalArgumentException("Size 0 quad!");
		}
		
		if (widthEastWest < 0 || widthNorthSouthOrHeight < 0)
		{
			throw new IllegalArgumentException("Negative sized quad!");
		}
		
		this.colX = colX;
		this.blockY = blockY;
		this.colZ = colZ;
		
		this.widthEastWest = widthEastWest;
		this.widthNorthSouthOrHeight = widthNorthSouthOrHeight;
		this.color = color;
		this.textureTileId = textureTileId;
		this.irisBlockMaterialId = irisBlockMaterialId;
		this.blockId = blockId;
		this.skyLight = skylight;
		this.blockLight = blockLight;
		this.direction = direction;
		this.topDrops = 0;
		this.usesModelUv = false;
		this.modelQuad = null;
		this.modelOffsetX256 = 0;
		this.modelOffsetY256 = 0;
		this.modelOffsetZ256 = 0;
		this.isFlatNearSide = false;
		this.sortKeyEastWest = computeSortKey(direction, true);
		this.sortKeyNorthSouth = computeSortKey(direction, false);
	}
	private long computeSortKey(EDhDirection dir, boolean eastWest)
	{
		if (eastWest)
		{
			switch (dir.axis)
			{
				case X: return (long) colX << 48 | (long) blockY << 32 | (long) colZ << 16;
				case Y: return (long) blockY << 48 | (long) colZ << 32 | (long) colX << 16;
				case Z: return (long) colZ << 48 | (long) blockY << 32 | (long) colX << 16;
				default: throw new IllegalArgumentException("Invalid Axis enum: [" + dir.axis + "].");
			}
		}
		else
		{
			switch (dir.axis)
			{
				case X: return (long) colX << 48 | (long) colZ << 32 | (long) blockY << 16;
				case Y: return (long) blockY << 48 | (long) colX << 32 | (long) colZ << 16;
				case Z: return (long) colZ << 48 | (long) colX << 32 | (long) blockY << 16;
				default: throw new IllegalArgumentException("Invalid Axis enum: [" + dir.axis + "].");
			}
		}
	}
	
	//endregion
	
	
	
	/**
	 * Attempts to merge the given quad into this one.
	 *
	 * @param detailLevel the detail level of the LOD columns these quads were built from,
	 *                    used to convert the merge width limit from blocks to column units
	 * @return true if the quads were merged, false otherwise.
	 */
	public boolean tryMerge(BufferQuad quad, BufferMergeDirectionEnum mergeDirection, byte detailLevel)
	{
		if (quad.hasError || this.hasError)
		{
			return false;
		}
		
		// only merge quads that are in the same direction
		if (this.direction != quad.direction
			// sloped quads can't be merged
			|| this.topDrops != quad.topDrops
			|| !FluidSurfaceUtil.isFlat(this.topDrops)
			// model quads keep their shape
			|| this.modelQuad != null
			|| quad.modelQuad != null
			// vertex uvs can't repeat across a merged quad
			|| this.usesModelUv
			|| quad.usesModelUv)
		{
			return false;
		}
		
		// make sure these quads share the same perpendicular axis
		if ((mergeDirection == BufferMergeDirectionEnum.EastWest && this.blockY != quad.blockY)
			|| (mergeDirection == BufferMergeDirectionEnum.NorthSouthOrUpDown && this.colX != quad.colX))
		{
			return false;
		}
		
		
		// get the position of each quad to compare against
		short thisPerpendicularCompareStartPos; // edge perpendicular to the merge direction
		short thisParallelCompareStartPos; // edge parallel to the merge direction
		short otherPerpendicularCompareStartPos;
		short otherParallelCompareStartPos;
		switch (this.direction.axis)
		{
			case X:
				if (mergeDirection == BufferMergeDirectionEnum.EastWest)
				{
					thisPerpendicularCompareStartPos = this.colZ;
					thisParallelCompareStartPos = this.colX;
					
					otherPerpendicularCompareStartPos = quad.colZ;
					otherParallelCompareStartPos = quad.colX;
				}
				else //if (mergeDirection == MergeDirection.NorthSouthOrUpDown)
				{
					thisPerpendicularCompareStartPos = this.blockY;
					thisParallelCompareStartPos = this.colZ;
					
					otherPerpendicularCompareStartPos = quad.blockY;
					otherParallelCompareStartPos = quad.colZ;
				}
				break;
			
			case Y:
				if (mergeDirection == BufferMergeDirectionEnum.EastWest)
				{
					thisPerpendicularCompareStartPos = this.colX;
					thisParallelCompareStartPos = this.colZ;
					
					otherPerpendicularCompareStartPos = quad.colX;
					otherParallelCompareStartPos = quad.colZ;
				}
				else //if (mergeDirection == MergeDirection.NorthSouthOrUpDown)
				{
					thisPerpendicularCompareStartPos = this.colZ;
					thisParallelCompareStartPos = this.blockY;
					
					otherPerpendicularCompareStartPos = quad.colZ;
					otherParallelCompareStartPos = quad.blockY;
				}
				break;
			
			case Z:
				if (mergeDirection == BufferMergeDirectionEnum.EastWest)
				{
					thisPerpendicularCompareStartPos = this.colX;
					thisParallelCompareStartPos = this.colZ;
					
					otherPerpendicularCompareStartPos = quad.colX;
					otherParallelCompareStartPos = quad.colZ;
				}
				else //if (mergeDirection == MergeDirection.NorthSouthOrUpDown)
				{
					thisPerpendicularCompareStartPos = this.blockY;
					thisParallelCompareStartPos = this.colZ;
					
					otherPerpendicularCompareStartPos = quad.blockY;
					otherParallelCompareStartPos = quad.colZ;
				}
				break;
			
			default: // shouldn't normally happen, just here to make the compiler happy
				throw new IllegalArgumentException("Unsupported axis: ["+this.direction.axis+"]");
		}
		
		// get the width of this quad in the relevant axis
		short thisPerpendicularCompareWidth;
		short thisParallelCompareWidth;
		short otherPerpendicularCompareWidth;
		short otherParallelCompareWidth;
		if (mergeDirection == BufferMergeDirectionEnum.EastWest)
		{
			thisPerpendicularCompareWidth = this.widthEastWest;
			thisParallelCompareWidth = this.widthNorthSouthOrHeight;
			
			otherPerpendicularCompareWidth = quad.widthEastWest;
			otherParallelCompareWidth = quad.widthNorthSouthOrHeight;
		}
		else
		{
			thisPerpendicularCompareWidth = this.widthNorthSouthOrHeight;
			thisParallelCompareWidth = this.widthEastWest;
			
			otherPerpendicularCompareWidth = quad.widthNorthSouthOrHeight;
			otherParallelCompareWidth = quad.widthEastWest;
		}
		
		
		
		// side faces merging North/South are merging vertically
		boolean mergingVertically = 
			(this.direction.axis != EDhDirection.Axis.Y)
			&& (mergeDirection == BufferMergeDirectionEnum.NorthSouthOrUpDown);
		int maxQuadWidth = getMaxMergeWidth(mergingVertically ? LodUtil.BLOCK_DETAIL_LEVEL : detailLevel);
		
		// FIXME: TEMP: Hard limit for width
		if (thisPerpendicularCompareWidth >= maxQuadWidth)
		{
			return false;
		}
		if (Math.floorDiv(otherPerpendicularCompareStartPos, maxQuadWidth)
				!= Math.floorDiv(thisPerpendicularCompareStartPos, maxQuadWidth))
		{
			return false;
		}
		
		
		// check if these quads are adjacent
		if (thisPerpendicularCompareStartPos + thisPerpendicularCompareWidth < otherPerpendicularCompareStartPos ||
				thisParallelCompareStartPos != otherParallelCompareStartPos)
		{
			// these quads aren't adjacent, they can't be merged
			return false;
		}
		else if (thisPerpendicularCompareStartPos + thisPerpendicularCompareWidth > otherPerpendicularCompareStartPos)
		{
			if (thisPerpendicularCompareStartPos < otherPerpendicularCompareStartPos + otherPerpendicularCompareWidth)
			{
				// these quads are overlapping, they can't be merged
				
				// Overlapping quads appear to render correctly, why are we marking them as errored?
				// Is it possible the wrong quad will be extended thus the wrong color is rendered?
				// Or is that the height/depth might be wrong?
				if (Config.Client.Advanced.Debugging.showOverlappingQuadErrors.get())
				{
					quad.hasError = true;
					this.hasError = true;
				}
			}
			
			return false;
		}
		
		// only merge quads that have the same width edges
		if (thisParallelCompareWidth != otherParallelCompareWidth)
		{
			return false;
		}
		
		// do the quads' color, light, etc. match?
		// (quads sharing a texture tile can merge since the texture repeats per block)
		if (this.color != quad.color ||
				this.textureTileId != quad.textureTileId ||
				this.irisBlockMaterialId != quad.irisBlockMaterialId ||
				this.blockId != quad.blockId ||
				this.skyLight != quad.skyLight ||
				this.blockLight != quad.blockLight)
		{
			// we can only merge identically colored/lit quads
			return false;
		}
		
		// merge the two quads
		if (mergeDirection == BufferMergeDirectionEnum.NorthSouthOrUpDown)
		{
			this.widthNorthSouthOrHeight += quad.widthNorthSouthOrHeight;
		}
		else // if (mergeDirection == MergeDirection.EastWest)
		{
			this.widthEastWest += quad.widthEastWest;
		}
		
		// merge successful
		return true;
	}
	
	/**
	 * @param detailLevel the detail level of the units being merged,
	 *                    {@link LodUtil#BLOCK_DETAIL_LEVEL} for vertical (block) units.
	 * @return the max quad width in that detail level's units
	 */
	public static int getMaxMergeWidth(byte detailLevel)
	{
		// quad width should only be limited when earth curvature is enabled
		int maxBlockWidth = NORMAL_MAX_QUAD_BLOCK_WIDTH;
		if (Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get() != 0)
		{
			maxBlockWidth = MAX_QUAD_BLOCK_WIDTH_FOR_EARTH_CURVATURE;
		}
		
		// Both block widths are powers of 2, so this keeps the same merge limits and boundaries
		// as when the quads were in blocks.
		// Columns wider than the limit can't merge at all (a width of 1 is already at the limit).
		if (detailLevel >= Integer.SIZE - 1)
		{
			return 1;
		}
		return Math.max(1, maxBlockWidth >> detailLevel);
	}
	
	
	
}
