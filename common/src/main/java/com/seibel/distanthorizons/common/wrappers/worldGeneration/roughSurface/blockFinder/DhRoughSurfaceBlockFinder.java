package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.blockFinder;

#if MC_VER <= MC_1_18_2

/** 
 * this only works for MC 1.19.2 and newer
 * since older versions don't have the necessary
 * "RandomState" and surface rule MC objects.
 */
public class DhRoughSurfaceBlockFinder { }

#else

import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.common.wrappers.block.BiomeWrapper;
import com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper;
import com.seibel.distanthorizons.common.wrappers.world.ServerLevelWrapper;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.ChunkGenEvent;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.DhChunkGenerator;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.pos.DhChunkPos;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IBiomeWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IServerLevelWrapper;

import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

#if MC_VER <= MC_26_2_0
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
#else
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.MaterialSystem;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
#endif

#if MC_VER <= MC_26_3_0
import net.minecraft.world.level.levelgen.WorldGenerationContext;
#else
import net.minecraft.world.level.block.Blocks;
#endif

/**
 * Runs MC's surface rules for individual columns
 * so we can get the correct surface block without generating a chunk. <br><br>
 *
 * If the surface rules can't be used (IE superflat worlds or incompatible mods)
 * a few chunks are generated instead to guess which block each biome uses.
 */
public final class DhRoughSurfaceBlockFinder
{
	public static final DhLogger LOGGER = new DhLoggerBuilder()
		.name("LOD World Gen - Rough Surface Block")
		.fileLevelConfig(Config.Common.Logging.logWorldGenEventToFile)
		.build();
	
	/** used when the ground isn't covered by water */
	public static final int NO_WATER_HEIGHT = Integer.MIN_VALUE;
	
	/** 
	 * Surface rules can replace the top block with air or water (IE swamps),
	 * this is how many blocks down we'll look for something solid.
	 */
	private static final int MAX_BLOCKS_BELOW_SURFACE = 4;
	
	#if MC_VER <= MC_26_2_0
	/** 
	 * how many blocks the ground has to rise across a column (2 blocks wide)
	 * before MC considers it steep, matches MC's SteepMaterialCondition
	 */
	private static final int STEEP_HEIGHT_DIFFERENCE = 4;
	#endif
	
	
	private final IServerLevelWrapper serverLevelWrapper;
	private final int minHeight;
	
	
	// surface rules //
	//region surface rules
	
	/** 
	 * false if this world doesn't have surface rules or they failed,
	 * in which case the chunk gen fallback is used
	 */
	private volatile boolean surfaceRulesEnabled;
	
	// these are null if the surface rules aren't enabled
	private RandomState randomState;
	#if MC_VER <= MC_26_2_0
	private SurfaceSystem surfaceSystem;
	private SurfaceRules.RuleSource surfaceRule;
	#else
	private MaterialSystem materialSystem;
	private MaterialRule materialRule;
	#endif
	private BlockState defaultBlock;
	
	#if MC_VER <= MC_26_3_0
	private WorldGenerationContext worldGenContext;
	#endif
	
	//endregion surface rules
	
	
	
	// chunk gen fallback //
	//region chunk gen fallback
	
	/** needed to generate chunks surfaces to determine biome block mappings */
	private final DhChunkGenerator dhChunkGenerator;
	/** 
	 * It'd be nice to have this static so we could re-use data across worlds.
	 * However, we don't know what settings each world will have, so
	 * this information may not be valid and should be re-generated.
	 */
	private final ConcurrentHashMap<IBiomeWrapper, BlockCountPair> biomeToBlockWrapper = new ConcurrentHashMap<>();
	
	//endregion chunk gen fallback
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	/** @param useSurfaceRules if false the chunk gen fallback will always be used */
	public DhRoughSurfaceBlockFinder(IServerLevelWrapper serverLevelWrapper, DhChunkGenerator dhChunkGenerator, boolean useSurfaceRules)
	{
		this.serverLevelWrapper = serverLevelWrapper;
		this.dhChunkGenerator = dhChunkGenerator;
		
		ServerLevel serverLevel = ((ServerLevelWrapper) serverLevelWrapper).getWrappedMcObject();
		LevelHeightAccessor heightAccessor = serverLevel;
		ChunkGenerator chunkGenerator = serverLevel.getChunkSource().getGenerator();
		
		#if MC_VER < MC_1_21_3
		this.minHeight = heightAccessor.getMinBuildHeight();
		#else
		this.minHeight = heightAccessor.getMinY();
		#endif
		
		// worlds without noise (IE superflat) don't have surface rules
		this.surfaceRulesEnabled = useSurfaceRules && (chunkGenerator instanceof NoiseBasedChunkGenerator);
		if (!this.surfaceRulesEnabled)
		{
			return;
		}
		
		NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) chunkGenerator;
		NoiseGeneratorSettings settings = generator.generatorSettings().value();
		RandomState randomState = serverLevel.getChunkSource().randomState();
		
		this.randomState = randomState;
		
		#if MC_VER <= MC_26_2_0
		this.defaultBlock = settings.defaultBlock();
		this.surfaceSystem = randomState.surfaceSystem();
		this.surfaceRule = settings.surfaceRule();
		this.worldGenContext = new WorldGenerationContext(generator, heightAccessor);
		#elif MC_VER <= MC_26_3_0
		this.materialRule = settings.materialRule().value();
		this.defaultBlock = settings.defaultBlock();
		this.materialSystem = randomState.surfaceSystem();
		this.worldGenContext = new WorldGenerationContext(generator, heightAccessor);
		#else
		this.materialRule = settings.materialRule().value();
		// the surface rules always define a block, so this is just a fallback
		this.defaultBlock = Blocks.STONE.defaultBlockState();
		this.materialSystem = randomState.materialSystem();
		#endif
	}
	
	//endregion
	
	
	
	//==================//
	// request handling //
	//==================//
	//region request handling
	
	/**
	 * {@see #Request} for reasoning on a separate {@link Request} object
	 * is created and how it should be reused/handled.
	 */
	public Request createRequest() { return new Request(); }
	
	//endregion request handling
	
	
	
	//====================//
	// chunk gen fallback //
	//====================//
	//region chunk gen fallback
	
	private void disableSurfaceRules(String message, Exception e)
	{
		// this can run on multiple threads, only log the first failure
		if (this.surfaceRulesEnabled)
		{
			this.surfaceRulesEnabled = false;
			LOGGER.warn(message + ", falling back to guessing the surface based on generated chunks. Error: [" + e.getMessage() + "].", e);
		}
	}
	
	/** @return false if the chunk gen fallback is being used */
	public boolean isUsingSurfaceRules() { return this.surfaceRulesEnabled; }
	
	/** 
	 * Guesses which block is most likely to be 
	 * the surface for a given biome. <br>
	 * May change as more chunks are generated.
	 */
	private IBlockStateWrapper getFallbackSurfaceBlock(
		IBiomeWrapper desiredBiomeWrapper,
		int blockX, int blockZ)
	{
		// use the existing mapping if available
		BlockCountPair existingBlockCountPair = this.biomeToBlockWrapper.get(desiredBiomeWrapper);
		if (existingBlockCountPair != null)
		{
			return existingBlockCountPair.blockStateWrapper;
		}
		
		
		
		//=======================//
		// generate chunks to    //
		// determine the surface //
		// block                 //
		//=======================//
		//region
		
		AtomicReference<IBlockStateWrapper> fallbackBlockRef = new AtomicReference<>(null);
		
		HashMap<IBiomeWrapper, HashMap<IBlockStateWrapper, Integer>> biomeBlockCounts = new HashMap<>();
		{
			DhBlockPos2D centerBlockPos = new DhBlockPos2D(blockX, blockZ);
			DhChunkPos centerChunkPos = new DhChunkPos(centerBlockPos);
			
			// subtract 2 from each chunk pos so the target chunk is near the center
			DhChunkPos genMinChunkPos = new DhChunkPos(
				centerChunkPos.getX() - 1,
				centerChunkPos.getZ() - 1);
			
			ChunkGenEvent genEvent = new ChunkGenEvent(
				genMinChunkPos,
				// 4 chunks wide mean we get 1 to 2 chunks of buffer around the target position
				// hopefully this is enough to get a decent example of what the target chunk looks like
				4,
				this.dhChunkGenerator,
				EDhApiDistantGeneratorMode.SURFACE, EDhApiWorldGenerationStep.SURFACE,
				/*loadChunksFromDisk*/ false,
				(IChunkWrapper chunkWrapper) ->
				{
					for (int relX = 0; relX < LodUtil.CHUNK_WIDTH; relX++)
					{
						for (int relZ = 0; relZ < LodUtil.CHUNK_WIDTH; relZ++)
						{
							int height = chunkWrapper.getSolidHeightMapValue(relX, relZ);
							
							IBiomeWrapper biome = chunkWrapper.getBiome(relX, height, relZ);
							IBlockStateWrapper block = chunkWrapper.getBlockState(relX, height, relZ);
							
							HashMap<IBlockStateWrapper, Integer> blockCounts = biomeBlockCounts.computeIfAbsent(biome, b -> new HashMap<>());
							blockCounts.merge(block, 1, Integer::sum);
							
							// fallback in the off chance that every biome the chunk generates is invalid
							if (fallbackBlockRef.get() == null
								&& chunkWrapper.getChunkPos().equals(centerChunkPos)
								&& chunkWrapper.getChunkPos().contains(centerBlockPos))
							{
								fallbackBlockRef.set(block);
							}
						}
					}
				});
			this.dhChunkGenerator.generateChunks(genEvent);
		}
		
		//endregion
		
		
		
		//===================//
		// process generated //
		// biome/block pairs //
		//===================//
		//region
		
		for (IBiomeWrapper biome : biomeBlockCounts.keySet())
		{
			BlockCountPair newPair = getMostCommonBlockForBiomeFromMap(biomeBlockCounts, biome);
			if (newPair == null)
			{
				continue;
			}
			
			// require a moderate number of surface blocks be found
			// to prevent tiny biomes skewing the data
			if (newPair.count < 32)
			{
				continue;
			}
			
			
			// add this biome/block
			if (!this.biomeToBlockWrapper.containsKey(biome))
			{
				this.biomeToBlockWrapper.put(biome, newPair);
			}
			else
			{
				// replace the pair if it has a higher count than the previous best
				this.biomeToBlockWrapper.compute(biome, (IBiomeWrapper existingBiome, BlockCountPair existingPair) ->
				{
					if (existingPair == null
						|| existingPair.count < newPair.count)
					{
						return newPair;
					}
					
					return existingPair;
				});
			}
		}
		
		existingBlockCountPair = this.biomeToBlockWrapper.get(desiredBiomeWrapper);
		if (existingBlockCountPair != null)
		{
			return existingBlockCountPair.blockStateWrapper;
		}
		
		//endregion
		
		
		
		BlockCountPair pair = getMostCommonBlockForBiomeFromMap(biomeBlockCounts, desiredBiomeWrapper);
		if (pair != null)
		{
			// if we didn't find enough blocks to normally consider this
			// biome as "found"
			// use whatever we did find as a base
			this.biomeToBlockWrapper.putIfAbsent(desiredBiomeWrapper, pair);
		}
		
		BlockCountPair foundBlockPair = this.biomeToBlockWrapper.get(desiredBiomeWrapper);
		if (foundBlockPair != null)
		{
			return foundBlockPair.blockStateWrapper;
		}
		
		// if nothing was found that likely means the biomes in the chunk are corrupted
		// and/or invalid, just return the block in the exact center of
		// the generated area
		if (fallbackBlockRef.get() != null)
		{
			pair = new BlockCountPair(fallbackBlockRef.get(), 1);
			this.biomeToBlockWrapper.putIfAbsent(desiredBiomeWrapper, pair);
			return pair.blockStateWrapper;
		}
		
		
		// if no blocks were found for this biome at all
		// (first off: how?)
		// use dirt as a sane base
		{
			BlockStateWrapper dirtBlock = BlockStateWrapper.getDirtBlockStateWrapper(this.serverLevelWrapper);
			pair = new BlockCountPair(dirtBlock, 0);
			this.biomeToBlockWrapper.putIfAbsent(desiredBiomeWrapper, pair);
			return pair.blockStateWrapper;
		}
	}
	
	@Nullable
	private static BlockCountPair getMostCommonBlockForBiomeFromMap(
		HashMap<IBiomeWrapper, HashMap<IBlockStateWrapper, Integer>> biomeBlockCounts, IBiomeWrapper biome)
	{
		HashMap<IBlockStateWrapper, Integer> blockCounts = biomeBlockCounts.get(biome);
		if (blockCounts == null || blockCounts.isEmpty())
		{
			return null;
		}
		
		IBlockStateWrapper mostCommonBlock = null;
		int highestCount = -1;
		
		for (HashMap.Entry<IBlockStateWrapper, Integer> entry : blockCounts.entrySet())
		{
			if (entry.getValue() > highestCount)
			{
				highestCount = entry.getValue();
				mostCommonBlock = entry.getKey();
			}
		}
		
		return new BlockCountPair(mostCommonBlock, highestCount);
	}
	
	private static class BlockCountPair
	{
		public final IBlockStateWrapper blockStateWrapper;
		public final int count;
		
		public BlockCountPair(IBlockStateWrapper blockStateWrapper, int count)
		{
			this.blockStateWrapper = blockStateWrapper;
			this.count = count;
		}
		
		@Override
		public String toString()
		{
			// count first for easier reading with long block serials
			return this.count + " - " + this.blockStateWrapper.getSerialString();
		}
		
	}
	
	//endregion chunk gen fallback
	
	
	
	//================//
	// helper classes //
	//================//
	//region helper classes
	
	/**
	 * Holds the compiled surface rules and the last result. <br>
	 * Should be re-used for multiple columns since compiling the rules is relatively slow. <br>
	 * Not thread safe.
	 */
	public final class Request
	{
		// null if the surface rules aren't enabled
		#if MC_VER <= MC_26_2_0
		private SurfaceRules.Context ruleContext;
		private SurfaceRules.SurfaceRule ruleEvaluator;
		
		/** MC normally calculates this from the chunk's heightmap */
		private int gradientX;
		/** MC normally calculates this from the chunk's heightmap */
		private int gradientZ;
		#else
		private MaterialRuleContext ruleContext;
		private RuleEvaluator ruleEvaluator;
		#endif
		
		private Holder<Biome> biome;
		
		
		// results //
		//region results
		
		/** may be null if {@link Request#usedSurfaceRules} is false */
		@Nullable
		public BlockState blockState;
		public IBlockStateWrapper blockStateWrapper;
		/** the position directly above the solid surface, may be lower than what was passed in */
		public int yAboveSurface;
		/** the position directly above the water or {@link DhRoughSurfaceBlockFinder#NO_WATER_HEIGHT} */
		public int yAboveWater;
		/** if false the block was guessed using the chunk gen fallback */
		public boolean usedSurfaceRules;
		
		//endregion results
		
		
		
		//=============//
		// constructor //
		//=============//
		//region constructor
		
		private Request()
		{
			DhRoughSurfaceBlockFinder blockFinder = DhRoughSurfaceBlockFinder.this;
			if (!blockFinder.surfaceRulesEnabled)
			{
				return;
			}
			
			try
			{
				this.compileSurfaceRules();
			}
			catch (Exception e)
			{
				blockFinder.disableSurfaceRules("Unable to use MC's surface rules", e);
				this.ruleEvaluator = null;
			}
		}
		private void compileSurfaceRules()
		{
			DhRoughSurfaceBlockFinder blockFinder = DhRoughSurfaceBlockFinder.this;
			
			this.ruleContext = this.createRuleContext();
			
			#if MC_VER <= MC_26_2_0
			// MC checks the chunk's heightmap on either side of the column,
			// we use the LOD's heightmap instead since we don't have a chunk.
			// Note: MC only checks the north (-Z) and east (+X) facing slopes.
			this.ruleContext.steep = () ->
				this.gradientZ >= STEEP_HEIGHT_DIFFERENCE
				|| -this.gradientX >= STEEP_HEIGHT_DIFFERENCE;
			
			// MC uses the preliminary surface to prevent grass from generating in caves.
			// We only ever look at the surface so this can be skipped, which is good since it's slow to calculate.
			this.ruleContext.abovePreliminarySurface = () -> true;
			
			// the rules read the conditions above when compiled, so this must be done last
			this.ruleEvaluator = blockFinder.surfaceRule.apply(this.ruleContext);
			#else
			this.ruleEvaluator = blockFinder.materialRule.compile(this.ruleContext);
			#endif
		}
		
		#if MC_VER <= MC_26_2_0
		private SurfaceRules.Context createRuleContext()
		#else
		private MaterialRuleContext createRuleContext()
		#endif
		{
			DhRoughSurfaceBlockFinder blockFinder = DhRoughSurfaceBlockFinder.this;
			
			// MC only uses the chunk and noise chunk for the steep and preliminary surface conditions,
			// which are replaced in compileSurfaceRules()
			#if MC_VER <= MC_26_1_2
			return new SurfaceRules.Context(
				blockFinder.surfaceSystem, blockFinder.randomState,
				/*chunk*/ null, /*noiseChunk*/ null,
				(blockPos) -> this.biome,
				/*biomeRegistry, unused by MC*/ null,
				blockFinder.worldGenContext);
			#elif MC_VER <= MC_26_2_0
			return new SurfaceRules.Context(
				blockFinder.surfaceSystem, blockFinder.randomState,
				/*chunk*/ null, /*noiseChunk*/ null,
				(blockPos) -> this.biome,
				blockFinder.worldGenContext,
				/*possibleBiomes*/ null);
			#elif MC_VER <= MC_26_3_0
			return new MaterialRuleContext(
				blockFinder.materialSystem, blockFinder.randomState,
				blockFinder.createEmptyDensityVolume(), blockFinder.createDensitySamplers(),
				(blockPos) -> this.biome,
				blockFinder.worldGenContext,
				/*possibleBiomes*/ null);
			#else
			return new MaterialRuleContext(
				blockFinder.materialSystem, blockFinder.randomState,
				blockFinder.createEmptyDensityVolume(), blockFinder.createDensitySamplers(),
				(blockX, blockY, blockZ) -> this.biome,
				/*possibleBiomes*/ null);
			#endif
		}
		
		//endregion constructor
		
		
		
		//=============//
		// get surface //
		//=============//
		//region get surface
		
		/**
		 * Populates this object's result variables. <br>
		 * Uses MC's surface rules if possible, otherwise the chunk gen fallback.
		 *
		 * @param yAboveSurface the block position directly above the solid surface
		 * @param yAboveWater the block position directly above the water or {@link DhRoughSurfaceBlockFinder#NO_WATER_HEIGHT}
		 * @param gradientX the height difference between the +X and -X blocks
		 * @param gradientZ the height difference between the +Z and -Z blocks
		 */
		public void calculateSurfaceBlock(
			Holder<Biome> biome,
			int blockX, int blockZ,
			int yAboveSurface, int yAboveWater,
			int gradientX, int gradientZ)
		{
			DhRoughSurfaceBlockFinder blockFinder = DhRoughSurfaceBlockFinder.this;
			
			if (this.ruleEvaluator != null
				&& blockFinder.surfaceRulesEnabled)
			{
				try
				{
					this.runSurfaceRules(biome, blockX, blockZ, yAboveSurface, yAboveWater, gradientX, gradientZ);
					
					// adjacent columns often have the same block
					this.blockStateWrapper = BlockStateWrapper.fromBlockState(this.blockState, blockFinder.serverLevelWrapper, this.blockStateWrapper);
					this.usedSurfaceRules = true;
					return;
				}
				catch (Exception e)
				{
					// modded surface rules may need data we don't have (IE the chunk being generated)
					blockFinder.disableSurfaceRules("Unable to run MC's surface rules", e);
				}
			}
			
			
			// chunk gen fallback, doesn't change the surface or water height
			this.yAboveSurface = yAboveSurface;
			this.yAboveWater = yAboveWater;
			this.blockStateWrapper = blockFinder.getFallbackSurfaceBlock(
				BiomeWrapper.getBiomeWrapper(biome, blockFinder.serverLevelWrapper),
				blockX, blockZ);
			this.blockState = ((BlockStateWrapper) this.blockStateWrapper).blockState;
			this.usedSurfaceRules = false;
		}
		private void runSurfaceRules(
			Holder<Biome> biome,
			int blockX, int blockZ,
			int yAboveSurface, int yAboveWater,
			int gradientX, int gradientZ)
		{
			DhRoughSurfaceBlockFinder blockFinder = DhRoughSurfaceBlockFinder.this;
			
			this.biome = biome;
			this.blockState = blockFinder.defaultBlock;
			this.yAboveSurface = yAboveSurface;
			this.yAboveWater = yAboveWater;
			
			#if MC_VER <= MC_26_2_0
			this.gradientX = gradientX;
			this.gradientZ = gradientZ;
			this.ruleContext.updateXZ(blockX, blockZ);
			#else
			this.ruleContext.updateXZ(blockX, blockZ, gradientX, gradientZ);
			#endif
			
			
			// walk down until we find a valid surface block (or don't want to dig any deeper)
			for (int depth = 1; depth <= MAX_BLOCKS_BELOW_SURFACE; depth++)
			{
				int blockY = yAboveSurface - depth;
				if (blockY < blockFinder.minHeight)
				{
					return;
				}
				
				// Assume the ground is solid all the way down.
				// If this is too low MC will think this is a cave ceiling and 
				// use blocks that can't fall (IE sandstone instead of sand).
				int stoneDepthBelow = blockY - blockFinder.minHeight + 1;
				#if MC_VER <= MC_26_1_2
				this.ruleContext.updateY(depth, stoneDepthBelow, yAboveWater, blockX, blockY, blockZ);
				#else
				this.ruleContext.updateY(depth, stoneDepthBelow, yAboveWater, blockY);
				#endif
				
				BlockState foundState = this.ruleEvaluator.tryApply(blockX, blockY, blockZ);
				if (foundState == null)
				{
					// no rule means the block isn't changed
					foundState = blockFinder.defaultBlock;
				}
				
				
				FluidState fluidState = foundState.getFluidState();
				boolean isWater = fluidState.is(Fluids.WATER);
				if (!foundState.isAir() && !isWater)
				{
					this.blockState = foundState;
					this.yAboveSurface = blockY + 1;
					return;
				}
				
				if (isWater
					&& this.yAboveWater == NO_WATER_HEIGHT)
				{
					this.yAboveWater = blockY + 1;
				}
				this.yAboveSurface = blockY;
			}
		}
		
		//endregion get surface
		
	}
	
	
	
	// helper methods //
	//region helper methods
	
	#if MC_VER > MC_26_2_0
	/** only used to pre-calculate data for whole chunks, which we don't need */
	private DensityVolume createEmptyDensityVolume() { return new DensityVolume(1, 1, 1, 0, this.minHeight, 0); }
	
	private DensitySamplerSet createDensitySamplers()
	{
		SamplerContext samplerContext = SamplerContext.builder()
			.setUserFields(ContextMap.builder()
				.set(Beardifier.CONTEXT_KEY, Beardifier.EMPTY)
				.build())
			.enableCaches()
			.build();
		DensitySamplerSet densitySamplers = this.randomState.samplersWithContext(samplerContext);
		
		// MC uses the preliminary surface to prevent grass from generating in caves.
		// We only ever look at the surface so this can be skipped, which is good since it's slow to calculate.
		DensityFunction preliminarySurfaceFunction = this.materialSystem.preliminarySurfaceFunction();
		DensitySampler.Bound alwaysBelowSurfaceSampler = densitySamplers.get(DensityFunctions.constant(this.minHeight));
		
		return (densityFunction) ->
			(densityFunction == preliminarySurfaceFunction)
				? alwaysBelowSurfaceSampler
				: densitySamplers.get(densityFunction);
	}
	#endif
	
	//endregion helper methods
	//endregion helper classes
	
	
	
	
}
#endif
