package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.height;

#if MC_VER <= MC_1_18_2

/** this only works for MC 1.19.2 and newer */
public class DhRoughHeightMap { }

#else

import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen.DhRoughWorldGenLevel;
import com.seibel.distanthorizons.core.util.objects.posMap.Dh2DPosIntMap;

/** 
 * Finds the terrain height every few blocks and interpolates the rest,
 * since structures need the height for thousands of columns. <br><br>
 * 
 * Not thread safe.
 */
public final class DhRoughHeightMap implements DhRoughWorldGenLevel.IHeightGetter
{
	/** MC's terrain noise is also interpolated every 4 blocks, so this doesn't lose much detail */
	private static final int SPACING_IN_BLOCKS = 4;
	private static final int HEIGHT_NOT_FOUND = Integer.MIN_VALUE;
	
	private final DhRoughWorldGenLevel.IHeightGetter heightGetter;
	private final int levelMinHeight;
	/** only contains positions on the grid, IE multiples of {@link DhRoughHeightMap#SPACING_IN_BLOCKS} */
	private final Dh2DPosIntMap heightByGridPos = new Dh2DPosIntMap(HEIGHT_NOT_FOUND);
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	public DhRoughHeightMap(DhRoughWorldGenLevel.IHeightGetter heightGetter, int levelMinHeight)
	{
		this.heightGetter = heightGetter;
		this.levelMinHeight = levelMinHeight;
	}
	
	//endregion constructor
	
	
	
	@Override
	public int getYAboveSurface(int blockX, int blockZ)
	{
		int gridX = Math.floorDiv(blockX, SPACING_IN_BLOCKS) * SPACING_IN_BLOCKS;
		int gridZ = Math.floorDiv(blockZ, SPACING_IN_BLOCKS) * SPACING_IN_BLOCKS;
		if (gridX == blockX 
			&& gridZ == blockZ)
		{
			// we're at an exact grid point, return the exact height
			return this.getGridHeight(gridX, gridZ);
		}
		
		// interpolate the height from the known positions
		
		
		// naming scheme: height X Z
		int h00 = this.getGridHeight(gridX, gridZ);
		int h10 = this.getGridHeight(gridX + SPACING_IN_BLOCKS, gridZ);
		int h01 = this.getGridHeight(gridX, gridZ + SPACING_IN_BLOCKS);
		int h11 = this.getGridHeight(gridX + SPACING_IN_BLOCKS, gridZ + SPACING_IN_BLOCKS);
		
		double percentX = (blockX - gridX) / (double) SPACING_IN_BLOCKS;
		double percentZ = (blockZ - gridZ) / (double) SPACING_IN_BLOCKS;
		
		// don't create a slope between floating islands and the void
		if (h00 <= this.levelMinHeight 
			|| h10 <= this.levelMinHeight 
			|| h01 <= this.levelMinHeight 
			|| h11 <= this.levelMinHeight)
		{
			// round to the nearest position's height
			if (percentX < 0.5)
			{
				return ((percentZ < 0.5) ? h00 : h01);
			}
			else
			{
				return ((percentZ < 0.5) ? h10 : h11);
			}
		}
		
		// interpolate the XZ heights based on how close we are to each
		double north = h00 + (h10 - h00) * percentX;
		double south = h01 + (h11 - h01) * percentX;
		return (int) Math.round(north + (south - north) * percentZ);
	}
	private int getGridHeight(int gridX, int gridZ)
	{
		int height = this.heightByGridPos.get(gridX, gridZ);
		if (height == HEIGHT_NOT_FOUND)
		{
			height = this.heightGetter.getYAboveSurface(gridX, gridZ);
			this.heightByGridPos.put(gridX, gridZ, height);
		}
		return height;
	}
	
	
	
}
#endif
