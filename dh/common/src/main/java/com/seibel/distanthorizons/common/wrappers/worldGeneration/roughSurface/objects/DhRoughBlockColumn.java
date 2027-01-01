package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.objects;

#if MC_VER <= MC_1_18_2

/** this only works for MC 1.19.2 and newer */
public class DhRoughBlockColumn { }

#else

import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen.DhRoughWorldGenLevel;
import com.seibel.distanthorizons.core.util.objects.posMap.Dh2DPosObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import net.minecraft.world.level.block.state.BlockState;

/** 
 * A single X/Z position's important/tracked blocks (general tree or structure blocks), 
 * sorted bottom to top. <br><br>
 * 
 * Doesn't include terrain blocks.
 */
public final class DhRoughBlockColumn
{
	/** 
	 * Blocks deeper than this aren't visible so they aren't stored. 
	 * Slightly below the surface is kept to handle small differences in LOD height.
	 */
	private static final int MAX_BLOCKS_BELOW_SURFACE = 4;
	
	
	/** 
	 * The block position directly above the surface when these blocks were placed. 
	 * Should be used instead of the LOD's height, otherwise paths may be buried or floating.
	 */
	public final int yAboveSurface;
	
	/** there can be gaps */
	public final int[] blockHeights;
	public final BlockState[] blockStates;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	private DhRoughBlockColumn(int yAboveSurface, int[] blockHeights, BlockState[] blockStates)
	{
		this.yAboveSurface = yAboveSurface;
		this.blockHeights = blockHeights;
		this.blockStates = blockStates;
	}
	
	//endregion constructor
	
	
	
	//==========//
	// populate //
	//==========//
	//region populate
	
	/** Groups every block placed in the given level by its X/Z block position. */
	public static Dh2DPosObjectMap<DhRoughBlockColumn> createColumnByBlockPosFromPlacedBlocks(DhRoughWorldGenLevel level)
	{
		// group by column, the tree map sorts each column from bottom to top
		Dh2DPosObjectMap<Int2ObjectRBTreeMap<BlockState>> blockByHeightByXZPos = new Dh2DPosObjectMap<>();
		level.forEachPlacedBlock((blockX, blockY, blockZ, block) ->
		{
			int yAboveSurface = level.getYAboveSurface(blockX, blockZ);
			if (blockY < yAboveSurface - MAX_BLOCKS_BELOW_SURFACE)
			{
				// ignore blocks that are below the surface
				return;
			}
			else if (blockY >= yAboveSurface
				&& blockY >= level.getSeaLevel()
				&& block.isAir())
			{
				// ignore blocks that are already air
				return;
			}
			
			blockByHeightByXZPos
				.computeIfAbsent(blockX, blockZ, Int2ObjectRBTreeMap::new)
				.put(blockY, block);
		});
		
		// compress
		Dh2DPosObjectMap<DhRoughBlockColumn> columnByBlockPos = new Dh2DPosObjectMap<>(blockByHeightByXZPos.size());
		blockByHeightByXZPos.forEach((blockX, blockZ, blockByHeight) ->
		{
			int[] heights = new int[blockByHeight.size()];
			BlockState[] blockStates = new BlockState[blockByHeight.size()];
			int i = 0;
			for (Int2ObjectMap.Entry<BlockState> entry : blockByHeight.int2ObjectEntrySet())
			{
				heights[i] = entry.getIntKey();
				blockStates[i] = entry.getValue();
				i++;
			}
			
			int yAboveSurface = level.getYAboveSurface(blockX, blockZ);
			columnByBlockPos.put(blockX, blockZ, new DhRoughBlockColumn(yAboveSurface, heights, blockStates));
		});
		return columnByBlockPos;
	}
	
	//endregion populate
	
	
	
}
#endif
