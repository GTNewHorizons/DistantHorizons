package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.structures;

#if MC_VER <= MC_1_18_2

/** this only works for MC 1.19.2 and newer */
public class DhRoughStructure { }

#else

import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen.DhRoughWorldGenLevel;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.objects.DhRoughBlockColumn;
import com.seibel.distanthorizons.core.util.objects.posMap.Dh2DPosObjectMap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The blocks for a single structure (IE a whole village), stored by column.
 * Immutable once created, so it can be used by multiple threads.
 */
public final class DhRoughStructure
{
	/** used if a structure couldn't generate, IE it was in the wrong biome */
	public static final DhRoughStructure EMPTY = new DhRoughStructure(null, new ArrayList<>());
	
	/** how far outside a building the terrain is blended, measured in blocks */
	public static final int TERRAIN_BLEND_RADIUS = 8;
	
	
	/** null if empty */
	@Nullable
	private final BoundingBox boundingBox; // this is a MC object that could probably be replaced by our own implementation if it ever breaks/changes
	/** buildings that need flat ground */
	private final List<FlatArea> flatAreas;
	private final Dh2DPosObjectMap<DhRoughBlockColumn> columnByBlockPos = new Dh2DPosObjectMap<>();
	private int blockCount = 0;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	/** @param boundingBox must contain every block the structure can place */
	public static DhRoughStructure createWithoutBlocks(StructureStart start, BoundingBox boundingBox)
	{
		ArrayList<FlatArea> flatAreas = new ArrayList<>();
		
		// other TerrainAdjustment are only used underground
		TerrainAdjustment terrainAdjustment = start.getStructure().terrainAdaptation();
		if (terrainAdjustment == TerrainAdjustment.BEARD_THIN
			|| terrainAdjustment == TerrainAdjustment.BEARD_BOX)
		{
			for (StructurePiece piece : start.getPieces())
			{
				BoundingBox pieceBox = piece.getBoundingBox();
				if (!(piece instanceof PoolElementStructurePiece poolPiece))
				{
					flatAreas.add(new FlatArea(pieceBox, pieceBox.minY()));
				}
				else if (poolPiece.getElement().getProjection() == StructureTemplatePool.Projection.RIGID)
				{
					flatAreas.add(new FlatArea(pieceBox, pieceBox.minY() + poolPiece.getGroundLevelDelta()));
				}
				// paths follow the terrain, so they don't change it 
			}
		}
		
		return new DhRoughStructure(boundingBox, flatAreas);
	}
	private DhRoughStructure(@Nullable BoundingBox boundingBox, List<FlatArea> flatAreas)
	{
		this.boundingBox = boundingBox;
		this.flatAreas = flatAreas;
	}
	
	
	/** should only be called once, before other threads can see this object */
	public void setBlocksFromLevel(DhRoughWorldGenLevel level)
	{
		this.columnByBlockPos.putAll(DhRoughBlockColumn.createColumnByBlockPosFromPlacedBlocks(level));
		for (DhRoughBlockColumn column : this.columnByBlockPos.values())
		{
			this.blockCount += column.blockHeights.length;
		}
	}
	
	//endregion
	
	
	
	//=========//
	// getters //
	//=========//
	//region
	
	public boolean isEmpty() { return this.boundingBox == null; }
	public int getBlockCount() { return this.blockCount; }
	
	public boolean intersects(int minBlockX, int minBlockZ, int maxBlockX, int maxBlockZ)
	{
		return this.boundingBox != null
			&& this.boundingBox.intersects(minBlockX, minBlockZ, maxBlockX, maxBlockZ);
	}
	
	/** @return null if this structure doesn't have any blocks in the given column */
	@Nullable
	public DhRoughBlockColumn getBlockColumn(int blockX, int blockZ) { return this.columnByBlockPos.get(blockX, blockZ); }
	
	/** 
	 * MC flattens the ground around some structures (IE villages) 
	 * so buildings aren't floating or buried, this is a simplified version of that.
	 * 
	 * @param yAboveSurface the original block position directly above the surface
	 * @return the new block position directly above the surface
	 */
	public int getAdjustedYAboveSurface(int blockX, int blockZ, int yAboveSurface)
	{
		if (this.flatAreas.isEmpty()
			|| !this.intersects(blockX, blockZ, blockX, blockZ))
		{
			return yAboveSurface;
		}
		
		double maxWeight = 0;
		double weightSum = 0;
		double weightedHeightSum = 0;
		for (int i = 0; i < this.flatAreas.size(); i++)
		{
			FlatArea area = this.flatAreas.get(i);
			double weight = area.getYBlendingWeight(blockX, blockZ);
			if (weight > 0)
			{
				// max weight decides how far the terrain moves toward the flat height
				maxWeight = Math.max(maxWeight, weight);
				
				// prioritize the closest building
				
				// weight^4 is used so closer weights are used more than further ones.
				double priority = weight * weight * weight * weight;
				weightSum += priority;
				weightedHeightSum += priority * area.yAboveSurface;
			}
		}
		
		if (weightSum == 0)
		{
			return yAboveSurface;
		}
		
		double flatHeight = weightedHeightSum / weightSum;
		return (int) Math.round(yAboveSurface + ((flatHeight - yAboveSurface) * maxWeight));
	}
	
	//endregion
	
	
	
	//================//
	// helper classes //
	//================//
	//region
	
	private static final class FlatArea
	{
		private final BoundingBox box;
		/** the block position directly above the ground */
		private final int yAboveSurface;
		
		
		
		// constructor //
		//region constructor
		
		private FlatArea(BoundingBox box, int yAboveSurface)
		{
			this.box = box;
			this.yAboveSurface = yAboveSurface;
		}
		
		//endregion constructor
		
		
		
		// blending //
		//region blending
		
		/** 
		 * Used to determine how a flat surface will blend into the surrounding terrain.
		 * @return 1 inside the area, smoothly going down to 0 after {@link #TERRAIN_BLEND_RADIUS} 
		 */
		private double getYBlendingWeight(int blockX, int blockZ)
		{
			int distanceX = Math.max(0, Math.max(this.box.minX() - blockX, blockX - this.box.maxX()));
			int distanceZ = Math.max(0, Math.max(this.box.minZ() - blockZ, blockZ - this.box.maxZ()));
			
			// ignore anything outside the blend radius
			if (distanceX > TERRAIN_BLEND_RADIUS 
				|| distanceZ > TERRAIN_BLEND_RADIUS)
			{
				return 0;
			}
			
			double distance = Math.sqrt((distanceX * distanceX) + (distanceZ * distanceZ));
			double percent = Math.max(0, 1 - (distance / (TERRAIN_BLEND_RADIUS + 1))); // TODO explain this math
			return percent * percent * (3 - 2 * percent);
		}
		
		//endregion blending
	}
	
	//endregion
	
	
	
}
#endif
