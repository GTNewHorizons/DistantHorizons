package com.seibel.distanthorizons.common.wrappers.worldGeneration;

#if MC_VER <= MC_1_18_2

/** 
 * this generator only works for MC 1.19.2 and newer
 * since the older versions don't have the necessary 
 * "RandomState" and "DensityFunction" MC objects needed 
 */
public class DhRoughSurfaceGenerator { }

#else

import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import com.seibel.distanthorizons.common.wrappers.block.BiomeWrapper;
import com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper;
import com.seibel.distanthorizons.common.wrappers.world.ServerLevelWrapper;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.blockFinder.DhRoughSurfaceBlockFinder;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.features.DhRoughFeatureGenerator;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.height.DhRoughHeightMap;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.height.DhRoughSurfaceHeightFinder;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.objects.DhRoughBlockColumn;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.structures.DhRoughStructure;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.structures.DhRoughStructureGenerator;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.pos.DhChunkPos;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.util.objects.posMap.Dh2DPosObjectMap;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListCheckout;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListPool;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IBiomeWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IServerLevelWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.worldGeneration.IRoughGenerator;
import com.seibel.distanthorizons.coreapi.util.BitShiftUtil;
import com.seibel.distanthorizons.coreapi.util.MathUtil;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.*;

import org.jetbrains.annotations.Nullable;

import javax.annotation.WillNotClose;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen.DhRoughWorldGenLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public class DhRoughSurfaceGenerator implements IRoughGenerator
{
	public static final DhLogger LOGGER = new DhLoggerBuilder()
			.name("LOD World Gen - Rough Surface")
			.fileLevelConfig(Config.Common.Logging.logWorldGenEventToFile)
			.build();
	
	
	
	private final IServerLevelWrapper serverLevelWrapper;
	
	private static final PhantomArrayListPool ARRAY_LIST_POOL = new PhantomArrayListPool("TestWorldGen");
	
	private static final long NO_HEIGHT_GENERATED = Long.MIN_VALUE;
	private static final int NO_WATER_HEIGHT = Integer.MIN_VALUE;
	
	/** 
	 * Structures won't be generated for detail levels above this. <br>
	 * Each request covers 4x the area of the previous detail level, 
	 * so above this point finding structures takes longer than generating the terrain (3 is about 2x, 4 is about 6x) 
	 * and most buildings are only 1 or 2 columns wide.
	 */
	private static final byte MAX_STRUCTURE_DETAIL_LEVEL = 2;
	
	/** 
	 * Detail levels above this use {@link DhRoughFeatureGenerator#getCanopy} 
	 * instead of running MC's tree/feature generation for every chunk. <br>
	 * MC's tree generation is about 1ms per chunk, so using it for detail level 1 would make requests about 3x slower,
	 * where re-using a canopy is almost free.
	 */
	private static final byte MAX_REAL_FEATURE_DETAIL_LEVEL = 0;
	/**
	 * Ground cover (IE grass and flowers) is only rendered as block models at the block detail level,
	 * so generating it for anything larger would be wasted time. <br>
	 * Must be less than or equal to {@link #MAX_REAL_FEATURE_DETAIL_LEVEL} since it's placed alongside the real trees.
	 */
	private static final byte MAX_GROUND_COVER_DETAIL_LEVEL = LodUtil.BLOCK_DETAIL_LEVEL;
	/** canopy trees can't be placed in water deeper than this, MC allows some swamp trees to be in shallow water */
	private static final int MAX_CANOPY_WATER_DEPTH = 2;
	
	/** measured in blocks */
	private static final int MAX_UNDERWATER_HEIGHT_DEVIATION = 8;
	
	
	// commonly used blocks cached for quick access
	private final IBlockStateWrapper waterBlock;
	private final IBlockStateWrapper iceBlock;
	private final IBlockStateWrapper snowBlock;
	
	private final GenParams genParams;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	public DhRoughSurfaceGenerator(IServerLevelWrapper serverLevelWrapper, DhChunkGenerator dhChunkGenerator)
	{
		this.serverLevelWrapper = serverLevelWrapper;
		
		this.waterBlock = BlockStateWrapper.getWaterBlockStateWrapper(this.serverLevelWrapper);
		this.iceBlock = BlockStateWrapper.getIceBlockStateWrapper(this.serverLevelWrapper);
		this.snowBlock = BlockStateWrapper.getSnowBlockStateWrapper(this.serverLevelWrapper);
		
		this.genParams = new GenParams(dhChunkGenerator, this.serverLevelWrapper);
	}
	
	//endregion
	
	
	
	//============//
	// generation //
	//============//
	//region
	
	@Override
	public void generateSurface(
		int chunkPosMinX, int chunkPosMinZ,
		int posX, int posZ, byte detailLevel,
		IDhApiFullDataSource pooledFullDataSource,
		EDhApiDistantGeneratorMode generatorMode,
		Consumer<IDhApiFullDataSource> resultConsumer)
	{
		ArrayList<DhApiTerrainDataPoint> apiDataPoints = new ArrayList<>();
		int width = pooledFullDataSource.getWidthInDataColumns();
		
		this.genParams.createThreadLocals();

		try(PhantomArrayListCheckout checkout = ARRAY_LIST_POOL.checkoutLongArrays(3))
		{
			// we could probably get away with an int or short array,
			// but the checkout didn't handle int arrays at the time of writing
			// and I wanted to make sure we didn't hit any issues
			LongArrayList heightmap = checkout.getLongArray(0, width * width);
			LongArrayList tempHeightmap = checkout.getLongArray(1, width * width);
			LongArrayList tempNeighborHeights = checkout.getLongArray(2, 8); // 3x3 minus the center
			
			
			
			//=====================//
			// find surface height //
			//=====================//
			//region
			
			// clear old height
			for (int x = 0; x < width; x++)
			{
				for (int z = 0; z < width; z++)
				{
					heightmap.set(x + width * z, NO_HEIGHT_GENERATED);
				}
			}
			
			// only generate heights for 1 in 4 columns
			// to significantly speed up the process
			// the in-between columns will be averaged from the generated data.
			for (int x = 0; x < width; x+=2)
			{
				for (int z = 0; z < width; z+=2)
				{
					// convert to block pos
					int blockX = chunkPosMinX * 16 + (x * BitShiftUtil.powerOfTwo(detailLevel));
					int blockZ = chunkPosMinZ * 16 + (z * BitShiftUtil.powerOfTwo(detailLevel));
					
					int maxHeight = findYAboveSurface(this.genParams, blockX, blockZ);
					maxHeight -= this.serverLevelWrapper.getMinHeight(); // convert to level relative position
					
					heightmap.set(x + width * z, maxHeight);
				}
			}
			
			// necessary to clean up random water pockets on the surface
			smoothUnderwaterSpikes(width, 
				heightmap, 
				tempHeightmap, tempNeighborHeights,
				this.genParams.relativeSeaLevel,
				MAX_UNDERWATER_HEIGHT_DEVIATION);
			
			// interp heights
			for (int x = 0; x < width; x++)
			{
				for (int z = 0; z < width; z++)
				{
					long maxHeightLong = heightmap.getLong(x + width * z);
					if (maxHeightLong == NO_HEIGHT_GENERATED)
					{
						maxHeightLong = interpHeightFromAdjacentValues(x, z, width, heightmap);
						heightmap.set(x + width * z, maxHeightLong);
					}
				}
			}
			
			//endregion
			
			
			
			//=====================//
			// populate datasource //
			//=====================//
			//region
			
			// shared by every column in this request so climate noise can be re-used
			IBiomeGetter biomeGetter = createBiomeGetter(this.genParams);
			int levelMinHeight = this.serverLevelWrapper.getMinHeight();
			
			DhRoughSurfaceBlockFinder.Request surfaceBlockRequest = this.genParams.surfaceBlockFinder.createRequest();
			
			List<DhRoughStructure> dhRoughStructureList = this.getStructures(chunkPosMinX, chunkPosMinZ, width, detailLevel);
			Dh2DPosObjectMap<DhRoughBlockColumn> treeBlockColumnByBlockPos = this.generateFeatures(
				chunkPosMinX, chunkPosMinZ, width, detailLevel, 
				heightmap, biomeGetter, dhRoughStructureList);
			
			// Ground cover needs its own generation step so the renderer knows these columns have block models
			// while chunk generation still replaces them, if enabled.
			boolean groundCoverGenerated = (treeBlockColumnByBlockPos != null && detailLevel <= MAX_GROUND_COVER_DETAIL_LEVEL);
			EDhApiWorldGenerationStep generationStep = groundCoverGenerated ? EDhApiWorldGenerationStep.ROUGH_FEATURES : EDhApiWorldGenerationStep.SURFACE;
			
			
			
			for (int x = 0; x < width; x++)
			{
				for (int z = 0; z < width; z++)
				{
					// convert to block pos
					int blockX = chunkPosMinX * LodUtil.CHUNK_WIDTH + (x * BitShiftUtil.powerOfTwo(detailLevel));
					int blockZ = chunkPosMinZ * LodUtil.CHUNK_WIDTH + (z * BitShiftUtil.powerOfTwo(detailLevel));
					
					
					// surface height
					int relativeSurfaceHeight = (int) heightmap.getLong(x + width * z);
					for (int i = 0; i < dhRoughStructureList.size(); i++)
					{
						DhRoughBlockColumn structureBlockColumn = dhRoughStructureList.get(i).getBlockColumn(blockX, blockZ);
						if (structureBlockColumn != null)
						{
							relativeSurfaceHeight = structureBlockColumn.yAboveSurface;
						}
						else
						{
							// flatten the ground around buildings
							relativeSurfaceHeight = 
								dhRoughStructureList
								.get(i)
								.getAdjustedYAboveSurface(blockX, blockZ, relativeSurfaceHeight + levelMinHeight);
						}
						
						relativeSurfaceHeight -= levelMinHeight;
					}
					
					
					// water height
					int relativeWaterHeight = NO_WATER_HEIGHT;
					if (relativeSurfaceHeight < this.genParams.relativeSeaLevel)
					{
						// if the surface is 
						relativeWaterHeight = this.genParams.relativeSeaLevel;
					}
					
					
					// biome
					Holder<Biome> biomeHolder = getBiomeAtBlockPos(
						biomeGetter,
						blockX,
						relativeSurfaceHeight + levelMinHeight, // convert from level relative to block position
						blockZ);
					IBiomeWrapper biomeWrapper = BiomeWrapper.getBiomeWrapper(biomeHolder, this.serverLevelWrapper);
					
					
					// surface block
					IBlockStateWrapper surfaceBlock;
					{
						surfaceBlockRequest.calculateSurfaceBlock(
							biomeHolder,
							blockX, blockZ,
							relativeSurfaceHeight + levelMinHeight,
							(relativeWaterHeight != NO_WATER_HEIGHT) ? (relativeWaterHeight + levelMinHeight) : DhRoughSurfaceBlockFinder.NO_WATER_HEIGHT,
							getSurfaceGradient(heightmap, width, detailLevel, x, z, /*alongX*/ true),
							getSurfaceGradient(heightmap, width, detailLevel, x, z, /*alongX*/ false)
						);
						
						// the surface may have been lowered and/or covered with water
						relativeSurfaceHeight = surfaceBlockRequest.yAboveSurface - levelMinHeight; // - levelHeight to convert to a relative height
						if (surfaceBlockRequest.yAboveWater != DhRoughSurfaceBlockFinder.NO_WATER_HEIGHT)
						{
							relativeWaterHeight = surfaceBlockRequest.yAboveWater - levelMinHeight;
						}
						surfaceBlock = surfaceBlockRequest.blockStateWrapper;
					}
					
					
					
					// snow/ice
					boolean isFrozen;
					{
						#if MC_VER <= MC_26_2_0
					    isFrozen = biomeWrapper.isColdBiome();
					    #else
						isFrozen = this.isColumnFrozen(
							biomeHolder, surfaceBlock,
							blockX, blockZ,
							relativeSurfaceHeight, relativeWaterHeight);
						#endif
					}
					
					
					// populate the base surface data
					// (surface block/height, sea-level water, and air to the world height)
					this.populateSurfaceWaterAir(
						apiDataPoints, 
						relativeWaterHeight, relativeSurfaceHeight, 
						isFrozen, surfaceBlock, biomeWrapper, 
						this.genParams.relativeMaxHeight);
					
					
					// trees and structures
					{
						if (treeBlockColumnByBlockPos != null)
						{
							DhRoughBlockColumn treeColumn = treeBlockColumnByBlockPos.get(blockX, blockZ);
							if (treeColumn != null)
							{
								apiDataPoints = this.addBlocksToDataPoints(apiDataPoints, treeColumn, 0, relativeWaterHeight, biomeWrapper, this.genParams.relativeMaxHeight);
							}
						}
						else if (surfaceBlockRequest.usedSurfaceRules
							&& canSupportCanopy(surfaceBlockRequest.blockState)
							&& !hasStructureBlocks(dhRoughStructureList, blockX, blockZ)
							&& (relativeWaterHeight == NO_WATER_HEIGHT || relativeWaterHeight - relativeSurfaceHeight <= MAX_CANOPY_WATER_DEPTH))
						{
							DhRoughBlockColumn treeColumn = this.getCanopyBlockColumn(biomeHolder, blockX, blockZ, /*underwater*/ false);
							if (treeColumn != null)
							{
								// the canopy was generated on flat ground, move it to this column's height
								int heightOffset = (relativeSurfaceHeight + levelMinHeight) - treeColumn.yAboveSurface;
								apiDataPoints = this.addBlocksToDataPoints(apiDataPoints, treeColumn, heightOffset, relativeWaterHeight, biomeWrapper, this.genParams.relativeMaxHeight);
							}
						}
						else if (surfaceBlockRequest.usedSurfaceRules
							&& relativeWaterHeight != NO_WATER_HEIGHT
							&& relativeWaterHeight - relativeSurfaceHeight > MAX_CANOPY_WATER_DEPTH
							&& canSupportUnderwaterCanopy(surfaceBlockRequest.blockState)
							&& !hasStructureBlocks(dhRoughStructureList, blockX, blockZ))
						{
							// underwater features, IE coral
							DhRoughBlockColumn coralColumn = this.getCanopyBlockColumn(biomeHolder, blockX, blockZ, /*underwater*/ true);
							if (coralColumn != null)
							{
								// the canopy was generated on flat ground, move it to this column's height...
								int heightOffset = (relativeSurfaceHeight + levelMinHeight) - coralColumn.yAboveSurface;
								// ...and cut off anything that would reach the top water block, since coral is only placed in water
								int maxRelativeY = relativeWaterHeight - 1;
								apiDataPoints = this.addBlocksToDataPoints(apiDataPoints, coralColumn, heightOffset, relativeWaterHeight, biomeWrapper, maxRelativeY);
							}
						}
						
						for (int i = 0; i < dhRoughStructureList.size(); i++)
						{
							DhRoughBlockColumn structureColumn = dhRoughStructureList.get(i).getBlockColumn(blockX, blockZ);
							if (structureColumn != null)
							{
								apiDataPoints = this.addBlocksToDataPoints(apiDataPoints, structureColumn, 0, relativeWaterHeight, biomeWrapper, this.genParams.relativeMaxHeight);
							}
						}
					}
					
					
					// snow on surfaces
					if (isFrozen)
					{
						apiDataPoints = this.addSnowToTopBlock(apiDataPoints);
					}
					
					pooledFullDataSource.setApiDataPointColumn(x, z, generationStep, apiDataPoints);
				}
			}
		}
		finally
		{
			this.genParams.removeThreadLocals();
		}
		
		//endregion
		
		resultConsumer.accept(pooledFullDataSource);
	}
	
	
	// generator helpers //
	//region generator helpers
	
	private void populateSurfaceWaterAir(
		ArrayList<DhApiTerrainDataPoint> apiDataPoints, 
		int relativeYAboveWater, int relativeYAboveSurface, 
		boolean isFrozen, 
		IBlockStateWrapper surfaceBlock, IBiomeWrapper biomeWrapper, 
		int relativeMaxHeight)
	{
		// clear the pooled array before we start populating it
		apiDataPoints.clear();
		
		
		// surface light
		int surfaceSkyLight = LodUtil.MAX_MC_LIGHT;
		if (relativeYAboveWater != NO_WATER_HEIGHT)
		{
			surfaceSkyLight -= (relativeYAboveWater - relativeYAboveSurface);
			if (surfaceSkyLight < LodUtil.MIN_MC_LIGHT)
			{
				surfaceSkyLight = LodUtil.MIN_MC_LIGHT;
			}
		}
		
		
		// surface
		if (relativeYAboveSurface != 0) // will be 0 the column is only air (ie The End)
		{
			apiDataPoints.add(DhApiTerrainDataPoint.create((byte) 0, surfaceBlock.getLightEmission(), surfaceSkyLight, 0, relativeYAboveSurface,
				surfaceBlock, biomeWrapper));
		}
		
		
		// water
		if (relativeYAboveWater != NO_WATER_HEIGHT)
		{
			if (isFrozen)
			{
				int waterHeightDiff = (relativeYAboveWater - relativeYAboveSurface);
				if (waterHeightDiff >= 2)
				{
					// under-ice water
					apiDataPoints.add(DhApiTerrainDataPoint.create((byte) 0, 0, LodUtil.MAX_MC_LIGHT - 1, relativeYAboveSurface, relativeYAboveWater - 1,
						this.waterBlock, biomeWrapper));
					
					// surface ice
					apiDataPoints.add(DhApiTerrainDataPoint.create((byte) 0, 0, LodUtil.MAX_MC_LIGHT, relativeYAboveWater - 1, relativeYAboveWater,
						this.iceBlock, biomeWrapper));
				}
				else if (waterHeightDiff == 1)
				{
					// ice 
					apiDataPoints.add(DhApiTerrainDataPoint.create((byte) 0, 0, LodUtil.MAX_MC_LIGHT, relativeYAboveSurface, relativeYAboveWater,
						this.iceBlock, biomeWrapper));
				}
			}
			else
			{
				apiDataPoints.add(DhApiTerrainDataPoint.create((byte) 0, 0, LodUtil.MAX_MC_LIGHT, relativeYAboveSurface, relativeYAboveWater,
					this.waterBlock, biomeWrapper));
			}
			
			
			// update the surface height for the air step
			relativeYAboveSurface = relativeYAboveWater;
		}
		
		
		// air to world height
		if (relativeYAboveSurface < relativeMaxHeight) // will be equal if the column is solid to the top of the level
		{
			apiDataPoints.add(DhApiTerrainDataPoint.create((byte) 0, 0, LodUtil.MAX_MC_LIGHT, relativeYAboveSurface, relativeMaxHeight,
				BlockStateWrapper.AIR, biomeWrapper));
		}
	}
	
	private List<DhRoughStructure> getStructures(int chunkPosMinX, int chunkPosMinZ, int width, byte detailLevel)
	{
		DhRoughStructureGenerator structureGenerator = this.genParams.structureGenerator;
		if (structureGenerator == null
			|| detailLevel > MAX_STRUCTURE_DETAIL_LEVEL)
		{
			return Collections.emptyList();
		}
		
		int minBlockX = chunkPosMinX * LodUtil.CHUNK_WIDTH;
		int minBlockZ = chunkPosMinZ * LodUtil.CHUNK_WIDTH;
		int blockWidth = width * BitShiftUtil.powerOfTwo(detailLevel);
		return structureGenerator.getStructuresInBounds(
			minBlockX, minBlockZ,
			minBlockX + blockWidth - 1, minBlockZ + blockWidth - 1);
	}
	
	
	/** 
	 * Replaces part of the given column with a tree or structure's blocks.
	 * 
	 * @param heightOffset added to each block's height
	 * @param terrainDataPoints must be sorted bottom to top without any gaps
	 * @param maxRelativeY level relative, blocks at or above this height are cut off
	 * @return a new list, sorted bottom to top without any gaps
	 */
	private ArrayList<DhApiTerrainDataPoint> addBlocksToDataPoints(
		ArrayList<DhApiTerrainDataPoint> terrainDataPoints, DhRoughBlockColumn blockColumn, int heightOffset,
		int relativeYAboveWater, IBiomeWrapper biomeWrapper, int maxRelativeY)
	{
		int levelMinHeight = this.serverLevelWrapper.getMinHeight();
		int[] blockHeights = blockColumn.blockHeights;
		
		ArrayList<DhApiTerrainDataPoint> newDataPoints = new ArrayList<>();
		int lastTopY = 0;
		IBlockStateWrapper blockStateWrapper = null;
		for (int i = 0; i < blockHeights.length; )
		{
			// merge identical blocks
			int endIndex = i + 1;
			while (endIndex < blockHeights.length
				&& blockHeights[endIndex] == blockHeights[endIndex - 1] + 1
				&& blockColumn.blockStates[endIndex] == blockColumn.blockStates[i])
			{
				endIndex++;
			}
			
			// clamped since moved blocks could go outside the level
			int bottomY = MathUtil.clamp(lastTopY, blockHeights[i] + heightOffset - levelMinHeight, maxRelativeY);
			int topY = MathUtil.clamp(lastTopY, blockHeights[endIndex - 1] + 1 + heightOffset - levelMinHeight, maxRelativeY);
			if (bottomY == topY)
			{
				i = endIndex;
				continue;
			}
			addDataPointsBetweenMinMaxHeight(terrainDataPoints, newDataPoints, lastTopY, bottomY);
			
			// It gets darker underwater,
			// but it can't reach 0 since the renderer treats non-solid/liquid blocks (IE waterlogged coral fans)
			// without sky light as caves and removes them, leaving bubbles in the surrounding water.
			int skyLight = LodUtil.MAX_MC_LIGHT;
			if (relativeYAboveWater != NO_WATER_HEIGHT
				&& topY < relativeYAboveWater)
			{
				skyLight = Math.max(LodUtil.MIN_MC_LIGHT /*+ 1*/, LodUtil.MAX_MC_LIGHT - (relativeYAboveWater - topY));
			}
			
			blockStateWrapper = BlockStateWrapper.fromBlockState(blockColumn.blockStates[i], this.serverLevelWrapper, blockStateWrapper);
			newDataPoints.add(DhApiTerrainDataPoint.create((byte) 0, blockStateWrapper.getLightEmission(), skyLight, bottomY, topY,
				blockStateWrapper, biomeWrapper));
			
			lastTopY = topY;
			i = endIndex;
		}
		
		addDataPointsBetweenMinMaxHeight(terrainDataPoints, newDataPoints, lastTopY, Integer.MAX_VALUE);
		return newDataPoints;
	}
	
	/** covers the ground, leaves, roofs, etc. */
	private ArrayList<DhApiTerrainDataPoint> addSnowToTopBlock(ArrayList<DhApiTerrainDataPoint> dataPoints)
	{
		for (int i = dataPoints.size() - 1; i >= 0; i--)
		{
			DhApiTerrainDataPoint dataPoint = dataPoints.get(i);
			BlockState blockState = ((BlockStateWrapper) dataPoint.blockStateWrapper).blockState;
			if (blockState == null || blockState.isAir())
			{
				continue;
			}
			
			#if MC_VER <= MC_1_21_11
			boolean cannotSupportSnow = blockState.is(BlockTags.SNOW_LAYER_CANNOT_SURVIVE_ON);
			#else
			boolean cannotSupportSnow = blockState.is(BlockTags.CANNOT_SUPPORT_SNOW_LAYER);
			#endif
			
			if (blockState.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
				&& !cannotSupportSnow
				&& dataPoint.topYBlockPos < this.genParams.relativeMaxHeight)
			{
				// grass has a snowy version
				IDhApiBlockStateWrapper topBlock = dataPoint.blockStateWrapper;
				if (blockState.hasProperty(BlockStateProperties.SNOWY))
				{
					topBlock = BlockStateWrapper.fromBlockState(blockState.setValue(BlockStateProperties.SNOWY, true), this.serverLevelWrapper);
				}

				int snowBottomY = dataPoint.topYBlockPos;
				int snowTopY = snowBottomY + 1;

				ArrayList<DhApiTerrainDataPoint> newDataPoints = new ArrayList<>();
				addDataPointsBetweenMinMaxHeight(dataPoints, newDataPoints, 0, dataPoint.bottomYBlockPos);
				newDataPoints.add(DhApiTerrainDataPoint.create(
					dataPoint.detailLevel, dataPoint.blockLightLevel, dataPoint.skyLightLevel, dataPoint.bottomYBlockPos, snowBottomY,
					topBlock, dataPoint.biomeWrapper));
				newDataPoints.add(DhApiTerrainDataPoint.create(
					dataPoint.detailLevel, this.snowBlock.getLightEmission(), LodUtil.MAX_MC_LIGHT, snowBottomY, snowTopY,
					this.snowBlock, dataPoint.biomeWrapper));
				addDataPointsBetweenMinMaxHeight(dataPoints, newDataPoints, snowTopY, Integer.MAX_VALUE);
				return newDataPoints;
			}
			return dataPoints;
		}
		return dataPoints;
	}
	
	/** adds the part of each input datapoint that's between the given heights */
	private static void addDataPointsBetweenMinMaxHeight(
		ArrayList<DhApiTerrainDataPoint> inputDataPoints, ArrayList<DhApiTerrainDataPoint> outputDataPoints, 
		int minY, int maxY)
	{
		for (int i = 0; i < inputDataPoints.size(); i++)
		{
			DhApiTerrainDataPoint dataPoint = inputDataPoints.get(i);
			int bottomY = Math.max(dataPoint.bottomYBlockPos, minY);
			int topY = Math.min(dataPoint.topYBlockPos, maxY);
			if (bottomY < topY)
			{
				outputDataPoints.add(DhApiTerrainDataPoint.create(
					dataPoint.detailLevel, dataPoint.blockLightLevel, dataPoint.skyLightLevel, bottomY, topY,
					dataPoint.blockStateWrapper, dataPoint.biomeWrapper));
			}
		}
	}
	
	private static long interpHeightFromAdjacentValues(int x, int z, int width, LongArrayList heightmap)
	{
		long maxHeightLong;
		
		int x0 = (x / 2) * 2;
		int z0 = (z / 2) * 2;
		// clamp to width - 2 since that's the last known column/row
		int x1 = Math.min(x0 + 2, width - 2);
		int z1 = Math.min(z0 + 2, width - 2);
		
		long h00 = heightmap.getLong(x0 + width * z0);
		long h10 = heightmap.getLong(x1 + width * z0);
		long h01 = heightmap.getLong(x0 + width * z1);
		long h11 = heightmap.getLong(x1 + width * z1);
		
		double xLerp = (x1 != x0) ? (double) (x - x0) / (x1 - x0) : 0.0;
		double zLerp = (z1 != z0) ? (double) (z - z0) / (z1 - z0) : 0.0;
		
		double top = h00 + (h10 - h00) * xLerp;
		double bottom = h01 + (h11 - h01) * xLerp;
		double interpolated = top + (bottom - top) * zLerp;
		
		maxHeightLong = Math.round(interpolated);
		return maxHeightLong;
	}
	
	/**
	 * Raises datapoints that are below sealevel and are significantly
	 * different from the surrounding area. <Br>
	 * This is done to fix issues where there are singular pockets of
	 * water on the surface that don't match the actual terrain.
	 *
	 * @param maxDeviation how far in blocks a datapoint's height can differ from its
	 *                      neighbors' median before it's considered a spike
	 */
	private static void smoothUnderwaterSpikes(
		int width, 
		LongArrayList heightmap, 
		LongArrayList tempHeightmap, LongArrayList neighborHeights,
		int relativeSeaLevel, int maxDeviation)
	{
		// snapshot the original heights so we don't accidentally
		// sample against modified data
		LongArrayList originalHeightmap = tempHeightmap; // rename for clarity
		originalHeightmap.clear();
		originalHeightmap.addAll(0, heightmap);
		
		neighborHeights.clear();
		
		for (int x = 0; x < width; x+=2)
		{
			for (int z = 0; z < width; z+=2)
			{
				long centerHeight = originalHeightmap.getLong(x + width * z);
				if (centerHeight == NO_HEIGHT_GENERATED)
				{
					// shouldn't happen
					// ignore anything that isn't generated
					continue;
				}
				
				if (centerHeight > relativeSeaLevel)
				{
					// Only worry about datapoints that drop below sea level.
					// Smoothing out datapoints above sea level makes things look too smooth.
					// But not smoothing datapoints below sea level cause sampling issues
					// with caves/divots where the surface goes below sea level.
					continue;
				}
				
				
				
				// get neighbors //
				//region
				
				int neighborCounts = 0;
				for (int diffX = -2; diffX <= 2; diffX += 2)
				{
					for (int diffZ = -2; diffZ <= 2; diffZ += 2)
					{
						if (diffX == 0 
							&& diffZ == 0)
						{
							// ignore the center
							continue;
						}
						
						int neighborX = x + diffX;
						int neighborZ = z + diffZ;
						if (neighborX < 0 || neighborX >= width 
							|| neighborZ < 0 || neighborZ >= width)
						{
							// ignore points outside the heightmap
							continue;
						}
						
						long neighborVal = originalHeightmap.getLong(neighborX + width * neighborZ);
						if (neighborVal == NO_HEIGHT_GENERATED)
						{
							// ignore ungenerated points
							// shouldn't happen
							continue;
						}
						
						neighborHeights.add(neighborVal);
						neighborCounts++;
					}
				}
				
				//endregion
				
				
				if (neighborCounts == 0)
				{
					// shouldn't happen, but just in case
					continue;
				}
				
				neighborHeights.sort(Long::compare);
				long medianHeight = neighborHeights.getLong(neighborCounts / 2);
				
				boolean centerIsLower = centerHeight < medianHeight;
				if (!centerIsLower)
				{
					// only raise lower positions, don't drop higher ones
					continue;
				}
				
				
				
				// Only change the center height if it's significantly different
				// to the surrounding median.
				long centerDeviation = Math.abs(centerHeight - medianHeight);
				if (centerDeviation > maxDeviation)
				{
					heightmap.set(x + width * z, medianHeight);
				}
			}
		}
	}
	
	//endregion generator helpers
	//endregion
	
	
	
	//=====================//
	// block getting logic //
	//=====================//
	//region
	
	/** @return null if this world isn't using MC's surface rules */
	@Nullable
	private DhRoughSurfaceBlockFinder.Request tryCreateSurfaceBlockRequest()
	{
		DhRoughSurfaceBlockFinder surfaceBlockFinder = this.genParams.surfaceBlockFinder;
		DhRoughSurfaceBlockFinder.Request request = surfaceBlockFinder.createRequest();
		return surfaceBlockFinder.isUsingSurfaceRules() ? request : null;
	}
	
	/** 
	 * MC's surface rules expect the height difference between the blocks on either side of the target column.
	 * LOD columns are generally farther apart than that, so the difference has to be scaled down.
	 */
	private static int getSurfaceGradient(
		LongArrayList heightmap, int width, byte detailLevel, 
		int x, int z, boolean alongX)
	{
		int index = alongX ? x : z;
		int minIndex = Math.max(index - 1, 0);
		int maxIndex = Math.min(index + 1, width - 1);
		
		// TODO refactor
		long minHeight = alongX ? heightmap.getLong(minIndex + width * z) : heightmap.getLong(x + width * minIndex);
		long maxHeight = alongX ? heightmap.getLong(maxIndex + width * z) : heightmap.getLong(x + width * maxIndex);
		
		double blockDistance = (maxIndex - minIndex) * (double) BitShiftUtil.powerOfTwo(detailLevel);
		return (int) Math.round((maxHeight - minHeight) * 2 / blockDistance);
	}
	
	//endregion
	
	
	
	//=============//
	// biome logic //
	//=============//
	//region
	
	private static IBiomeGetter createBiomeGetter(GenParams genParams)
	{
		#if MC_VER <= MC_26_2_0
		return (quartX, quartY, quartZ) -> 
			genParams.biomeSource.getNoiseBiome(
				quartX, quartY, quartZ, 
				genParams.randomState.sampler()
			);
		#else
		return (quartX, quartY, quartZ) ->
		{
			return genParams.biomeSource
				.createCachingResolver(genParams.randomState)
				.getNoiseBiome(quartX, quartY, quartZ);
		};
		#endif
	}
	
	private static Holder<Biome> getBiomeAtBlockPos(
		IBiomeGetter biomeGetter,
		int blockX, int blockY, int blockZ)
	{
		return biomeGetter.getNoiseBiome(
			QuartPos.fromBlock(blockX),
			QuartPos.fromBlock(blockY),
			QuartPos.fromBlock(blockZ));
	}
	
	#if MC_VER > MC_26_2_0
	/** 
	 * Unlike {@link IBiomeWrapper#isColdBiome()} this handles temperature changes 
	 * due to height, so tall mountains will have snow on their peaks.
	 */
	private boolean isColumnFrozen(
		Holder<Biome> biomeHolder, IBlockStateWrapper surfaceBlock,
		int blockX, int blockZ,
		int relativeYAboveSurface, int relativeYAboveWater)
	{
		Biome biome = biomeHolder.value();
		int seaLevel = this.genParams.chunkGenerator.getSeaLevel();
		int levelMinHeight = this.serverLevelWrapper.getMinHeight();
		
		if (relativeYAboveWater != NO_WATER_HEIGHT)
		{
			// ice replaces the top water block
			BlockPos waterPos = new BlockPos(blockX, relativeYAboveWater + levelMinHeight - 1, blockZ);
			return !biome.warmEnoughToRain(waterPos, seaLevel);
		}
		
		// snow is placed on top of the surface
		BlockPos snowPos = new BlockPos(blockX, relativeYAboveSurface + levelMinHeight, blockZ);
		return biome.getPrecipitationAt(snowPos, seaLevel) == Biome.Precipitation.SNOW
			// snow can't be placed on some blocks (IE packed ice)
			&& !((BlockStateWrapper) surfaceBlock).blockState.is(BlockTags.CANNOT_SUPPORT_SNOW_LAYER);
	}
	#endif
	
	//endregion
	
	
	
	//=====================//
	// noise surface logic //
	//=====================//
	//region
	
	private static int findYAboveSurface(GenParams genParams, int blockX, int blockZ)
	{
		// super flat generates differently and
		// must be handled separately
		if (genParams.isSuperFlatWorld)
		{
			return findSuperFlatHeight(genParams, blockX, blockZ);
		}
		
		return genParams.heightFinder.findYAboveSurface(blockX, blockZ);
	}
	
	private static int findSuperFlatHeight(GenParams genParams, int blockX, int blockZ)
	{
		// if a height hasn't been found yet,
		// calculate it from a couple of actually generated chunks
		if (genParams.superFlatHeight == Integer.MIN_VALUE)
		{
			// this will fire on multiple threads the first time,
			// but that isn't a big deal
			
			AtomicInteger heightSumRef = new AtomicInteger(0);
			AtomicInteger heightCountRef = new AtomicInteger(0);
			
			// center pos shouldn't matter, but we'll do one at the requested position just in case
			DhChunkPos chunkPos = new DhChunkPos(new DhBlockPos2D(blockX, blockZ));
			ChunkGenEvent genEvent = new ChunkGenEvent(
				chunkPos,
				2,
				genParams.dhChunkGenerator,
				EDhApiDistantGeneratorMode.SURFACE, EDhApiWorldGenerationStep.SURFACE,
				/*loadChunksFromDisk*/ false,
				(IChunkWrapper chunkWrapper) ->
				{
					for (int x = 0; x < LodUtil.CHUNK_WIDTH; x++)
					{
						for (int z = 0; z < LodUtil.CHUNK_WIDTH; z++)
						{
							int height = chunkWrapper.getSolidHeightMapValue(x, z);
							heightSumRef.addAndGet(height);
							heightCountRef.incrementAndGet();
						}
					}
				});
			genParams.dhChunkGenerator.generateChunks(genEvent);
			
			int averageHeight = heightSumRef.get() / heightCountRef.get();
			genParams.superFlatHeight = averageHeight;
		}
		
		// using a cached value makes world gen very fast
		return genParams.superFlatHeight;
	}
	
	
	//endregion
	
	
	
	//====================//
	// feature/tree logic //
	//====================//
	//region feature/tree logic
	
	/** @return null if {@link DhRoughFeatureGenerator#getCanopy} should be used instead */
	@Nullable
	private Dh2DPosObjectMap<DhRoughBlockColumn> generateFeatures(
		int chunkPosMinX, int chunkPosMinZ, int width, byte detailLevel,
		LongArrayList heightmap, IBiomeGetter biomeGetter, List<DhRoughStructure> structures)
	{
		if (detailLevel > MAX_REAL_FEATURE_DETAIL_LEVEL)
		{
			// detail level too low, use a canopy for speed
			return null;
		}
		
		DhRoughFeatureGenerator featureGenerator = this.genParams.treeGenerator;
		DhRoughSurfaceBlockFinder.Request surfaceFinderRequest = this.tryCreateSurfaceBlockRequest();
		if (featureGenerator == null
			|| surfaceFinderRequest == null)
		{
			// generation can't be done, use a canopy as a fallback
			return null;
		}
		
		
		
		int minBlockX = chunkPosMinX * LodUtil.CHUNK_WIDTH;
		int minBlockZ = chunkPosMinZ * LodUtil.CHUNK_WIDTH;
		int blocksPerColumn = BitShiftUtil.powerOfTwo(detailLevel);
		int blockWidth = width * blocksPerColumn;
		int levelMinHeight = this.serverLevelWrapper.getMinHeight();
		int seaLevel = this.genParams.chunkGenerator.getSeaLevel();
		
		// the heightmap doesn't include trees just outside this LOD
		DhRoughHeightMap outsideHeightGrid = new DhRoughHeightMap(this.genParams.heightFinder::findYAboveSurface, levelMinHeight);
		DhRoughWorldGenLevel.IHeightGetter heightGetter = 
			(blockX, blockZ) ->
			{
				int relativeX = blockX - minBlockX;
				int relativeZ = blockZ - minBlockZ;
				int height;
				if (relativeX >= 0 && relativeX < blockWidth
					&& relativeZ >= 0 && relativeZ < blockWidth)
				{
					int heightmapIndex = (relativeX / blocksPerColumn) + width * (relativeZ / blocksPerColumn);
					height = (int) heightmap.getLong(heightmapIndex) + levelMinHeight;
				}
				else
				{
					height = outsideHeightGrid.getYAboveSurface(blockX, blockZ);
				}
				
				return getStructureAdjustedYAboveSurface(structures, blockX, blockZ, height);
			};
		
		DhRoughWorldGenLevel roughWorldGenLevel = new DhRoughWorldGenLevel(
			this.genParams.serverLevel, seaLevel, heightGetter,
			new WorldgenRandom(new XoroshiroRandomSource(0L))
		);
		
		roughWorldGenLevel.setTreeSettings(
			biomeGetter::getNoiseBiome,
			// surface block getter
			(blockX, blockZ, yAboveSurface) ->
			{
				if (hasStructureBlocks(structures, blockX, blockZ))
				{
					// don't grow trees inside buildings
					return Blocks.STONE.defaultBlockState();
				}
				
				int gradientX = roughWorldGenLevel.getYAboveSurface(blockX + 1, blockZ) - roughWorldGenLevel.getYAboveSurface(blockX - 1, blockZ);
				int gradientZ = roughWorldGenLevel.getYAboveSurface(blockX, blockZ + 1) - roughWorldGenLevel.getYAboveSurface(blockX, blockZ - 1);
				
				surfaceFinderRequest.calculateSurfaceBlock(
					getBiomeAtBlockPos(biomeGetter, blockX, yAboveSurface, blockZ),
					blockX, blockZ, yAboveSurface,
					(yAboveSurface < seaLevel) ? seaLevel : DhRoughSurfaceBlockFinder.NO_WATER_HEIGHT,
					gradientX, gradientZ
				);
				return surfaceFinderRequest.blockState;
			});
		
		int widthInChunks = blockWidth / LodUtil.CHUNK_WIDTH;
		boolean includeGroundCover = (detailLevel <= MAX_GROUND_COVER_DETAIL_LEVEL);
		featureGenerator.generateFeatures(roughWorldGenLevel,
			chunkPosMinX - 1, chunkPosMinZ - 1,
			chunkPosMinX + widthInChunks, chunkPosMinZ + widthInChunks,
			includeGroundCover
		);
		return DhRoughBlockColumn.createColumnByBlockPosFromPlacedBlocks(roughWorldGenLevel);
	}
	/** @param yAboveSurface the block position directly above the surface */
	private static int getStructureAdjustedYAboveSurface(List<DhRoughStructure> structures, int blockX, int blockZ, int yAboveSurface)
	{
		for (int i = 0; i < structures.size(); i++)
		{
			yAboveSurface = structures.get(i).getAdjustedYAboveSurface(blockX, blockZ, yAboveSurface);
		}
		return yAboveSurface;
	}
	
	
	/** @param underwater if true the underwater canopy (IE coral) will be used instead of trees */
	@Nullable
	private DhRoughBlockColumn getCanopyBlockColumn(Holder<Biome> biomeHolder, int blockX, int blockZ, boolean underwater)
	{
		DhRoughFeatureGenerator treeGenerator = this.genParams.treeGenerator;
		if (treeGenerator == null)
		{
			return null;
		}
		
		DhRoughFeatureGenerator.IGroundBlockGetter groundBlockGetter = (biome, groundX, groundZ, yAboveSurface) ->
		{
			// only called once per biome, so creating a new request each time isn't an issue
			DhRoughSurfaceBlockFinder.Request blockFinderRequest = this.tryCreateSurfaceBlockRequest();
			if (blockFinderRequest == null)
			{
				return underwater ? Blocks.SAND.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
			}
			
			// the underwater canopy's ground is below sea level, so surface rules should use the ocean floor's blocks
			int yAboveWater = underwater ? this.genParams.chunkGenerator.getSeaLevel() : DhRoughSurfaceBlockFinder.NO_WATER_HEIGHT;
			blockFinderRequest.calculateSurfaceBlock(biome, groundX, groundZ, yAboveSurface, yAboveWater, 0, 0);
			return blockFinderRequest.blockState;
		};
		
		DhRoughFeatureGenerator.DhTreeCanopy canopy = underwater
			? treeGenerator.getUnderwaterCanopy(biomeHolder, groundBlockGetter)
			: treeGenerator.getCanopy(biomeHolder, groundBlockGetter);
		return (canopy != null) ? canopy.getBlockColumn(blockX, blockZ) : null;
	}
	
	
	// helper methods //
	//region helper methods
	
	private static boolean hasStructureBlocks(List<DhRoughStructure> structures, int blockX, int blockZ)
	{
		for (int i = 0; i < structures.size(); i++)
		{
			if (structures.get(i).getBlockColumn(blockX, blockZ) != null)
			{
				return true;
			}
		}
		return false;
	}
	
	
	
	private static boolean canSupportCanopy(@Nullable BlockState surfaceBlock)
	{
		if (surfaceBlock == null)
		{
			return false;
		}
		
		boolean supportsVegetation;
		{
			#if MC_VER <= MC_1_21_11
			// closest match to the newer "supports vegetation" tag
			supportsVegetation = surfaceBlock.is(BlockTags.DIRT);
			#else
			supportsVegetation = surfaceBlock.is(BlockTags.SUPPORTS_VEGETATION);
			#endif
		}
		
		return supportsVegetation
			|| surfaceBlock.is(Blocks.SNOW_BLOCK) // snowy mountains
			|| surfaceBlock.is(Blocks.POWDER_SNOW)
			|| surfaceBlock.is(Blocks.END_STONE); // chorus plants
	}
	
	/** solid ocean floors, coral won't generate on blocks like magma */
	private static boolean canSupportUnderwaterCanopy(@Nullable BlockState surfaceBlock)
	{
		return surfaceBlock != null
			&& surfaceBlock.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)
			&& !surfaceBlock.is(Blocks.MAGMA_BLOCK);
	}
	
	//endregion helper methods
	//endregion feature/tree logic
	
	
	
	//================//
	// base overrides //
	//================//
	//region
	
	@Override 
	public void close()
	{
		// nothing currently needed
	}
	
	//endregion
	
	
	
	//================//
	// helper classes //
	//================//
	//region
	
	private static class GenParams
	{
		/** needed to generate chunks surfaces to determine biome block mappings */
		@WillNotClose
		public final DhChunkGenerator dhChunkGenerator;
		
		public ServerLevel serverLevel;
		public RandomState randomState;
		public ChunkGenerator chunkGenerator;
		public BiomeSource biomeSource;
		
		public int relativeSeaLevel;
		public int relativeMaxHeight;
		
		private final DhRoughSurfaceHeightFinder heightFinder;
		private final DhRoughSurfaceBlockFinder surfaceBlockFinder;
		
		/** null if this world doesn't have structures */
		@Nullable
		private DhRoughStructureGenerator structureGenerator = null;
		/** null if this world doesn't have trees */
		@Nullable
		private DhRoughFeatureGenerator treeGenerator = null;
		
		public boolean isSuperFlatWorld;
		public int superFlatHeight = Integer.MIN_VALUE;
		
		
		//=============//
		// constructor //
		//=============//
		//region
		
		public GenParams(DhChunkGenerator dhChunkGenerator, IServerLevelWrapper serverLevelWrapper)
		{
			this.dhChunkGenerator = dhChunkGenerator;
			
			this.serverLevel = ((ServerLevelWrapper)serverLevelWrapper).getWrappedMcObject();
			this.randomState = this.serverLevel.getChunkSource().randomState();
			this.chunkGenerator = this.serverLevel.getChunkSource().getGenerator();
			this.biomeSource = this.chunkGenerator.getBiomeSource();
			
			// ServerLevel has an incorrect seaLevel getter for MC 1.21.1, so we need to get it from the
			// chunk generator
			this.relativeSeaLevel = this.chunkGenerator.getSeaLevel() - serverLevelWrapper.getMinHeight();
			// the wrapper's "max height" is the level's height in blocks, not the highest block position
			this.relativeMaxHeight = serverLevelWrapper.getMaxHeight();
			
			
			// superflat worlds don't have the noise functions we normally use
			this.isSuperFlatWorld = this.chunkGenerator
				.getClass()
				.equals(FlatLevelSource.class);
			
			// the nether can't have a surface generated 
			if (serverLevelWrapper.hasCeiling())
			{
				this.isSuperFlatWorld = true;
			}
			
			
			
			// density setup //
			//region
			
			int maxHeightExclusive = serverLevelWrapper.getMinHeight() + serverLevelWrapper.getMaxHeight();
			this.heightFinder = new DhRoughSurfaceHeightFinder(
				this.serverLevel, this.randomState, 
				serverLevelWrapper.getMinHeight(), maxHeightExclusive);
			
			this.surfaceBlockFinder = new DhRoughSurfaceBlockFinder(
				serverLevelWrapper, dhChunkGenerator,
				/*useSurfaceRules*/ !this.isSuperFlatWorld);
			
			if (!this.isSuperFlatWorld
				&& this.chunkGenerator instanceof NoiseBasedChunkGenerator)
			{
				try
				{
					// the wrapper's "max height" is the level's height in blocks, not the highest block position
					this.treeGenerator = new DhRoughFeatureGenerator(this.serverLevel, this.chunkGenerator,
						serverLevelWrapper.getMinHeight(), serverLevelWrapper.getMaxHeight());
				}
				catch (Exception e)
				{
					LOGGER.warn("Unable to set up rough tree generation, trees will be missing from distant LODs until their chunks are generated. Error: [" + e.getMessage() + "].", e);
				}
				
				if (this.serverLevel.structureManager().shouldGenerateStructures())
				{
					try
					{
						this.structureGenerator = new DhRoughStructureGenerator(
							this.serverLevel, this.chunkGenerator,
							this.heightFinder::findYAboveSurface);
					}
					catch (Exception e)
					{
						LOGGER.warn("Unable to set up rough structure generation, structures will be missing from distant LODs until their chunks are generated. Error: [" + e.getMessage() + "].", e);
					}
				}
			}
			
			//endregion
			
		}
		
		//endregion
		
		
		public void createThreadLocals() { this.heightFinder.createThreadLocal(); }
		public void removeThreadLocals() { this.heightFinder.removeThreadLocal(); }
	}
	
	/** wraps MC's biome lookup, whose class name and parameters change between MC versions */
	@FunctionalInterface
	private interface IBiomeGetter
	{
		/** positions are in quarts, IE block position / 4 */
		Holder<Biome> getNoiseBiome(int quartX, int quartY, int quartZ);
	}
	
	//endregion
	
	
	
}

#endif