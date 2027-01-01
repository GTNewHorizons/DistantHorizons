package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.features;

#if MC_VER <= MC_1_18_2

/** this only works for MC 1.19.2 and newer */
public class DhRoughFeatureGenerator { }

#else

import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen.DhRoughWorldGenLevel;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.objects.DhRoughBlockColumn;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.util.objects.posMap.Dh2DPosObjectMap;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.feature.AbstractHugeMushroomFeature;
import net.minecraft.world.level.levelgen.feature.BlockColumnFeature;
import net.minecraft.world.level.levelgen.feature.ChorusPlantFeature;
import net.minecraft.world.level.levelgen.feature.CoralTreeFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.HugeFungusFeature;
import net.minecraft.world.level.levelgen.feature.RandomSelectorFeature;
import net.minecraft.world.level.levelgen.feature.SimpleBlockFeature;
import net.minecraft.world.level.levelgen.feature.SimpleRandomSelectorFeature;
import net.minecraft.world.level.levelgen.feature.SpikeFeature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

#if MC_VER <= MC_1_21_11
import net.minecraft.world.level.levelgen.feature.RandomPatchFeature;
#endif

#if MC_VER <= MC_26_2_0
import net.minecraft.world.level.levelgen.feature.CoralFeature;
import net.minecraft.world.level.levelgen.feature.KelpFeature;
import net.minecraft.world.level.levelgen.feature.SeagrassFeature;
#else
import net.minecraft.world.level.levelgen.feature.CoralClawFeature;
#endif

#if MC_VER > MC_26_1_2
import net.minecraft.world.level.levelgen.feature.WeightedRandomSelectorFeature;
#endif

#if MC_VER > MC_26_2_0
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
#endif

/**
 * Generates trees and some plants (specifically grass and seagrass)
 * without needing chunks. <br><br>
 * 
 * Has two modes: <br>
 * - {@link DhRoughFeatureGenerator#generateFeatures}: runs MC's tree generation, 
 *      which puts most trees where they should be but gets slow for large areas. 
 *      Can also generate ground cover (IE grass, flowers, and seagrass). <br>
 * - {@link DhRoughFeatureGenerator#getCanopy}: re-uses a small area of trees for the whole biome,
 *      which has the correct type and number of trees, but not in the correct position.
 *      {@link DhRoughFeatureGenerator#getUnderwaterCanopy} does the same for underwater features (IE coral).
 */
public final class DhRoughFeatureGenerator
{
	private static final DhLogger LOGGER = new DhLoggerBuilder()
		.name("LOD World Gen - Rough Trees")
		.fileLevelConfig(Config.Common.Logging.logWorldGenEventToFile)
		.build();
	
	/** other steps contain ores, lakes, etc. */
	private static final int[] TREE_WORLD_GEN_STEP_ORDINAL = new int[]
	{
		GenerationStep.Decoration.SURFACE_STRUCTURES.ordinal(), // ice spikes
		GenerationStep.Decoration.VEGETAL_DECORATION.ordinal()
	};
	
	/** how far apart to check for biomes */
	private static final int BIOME_SAMPLE_BLOCK_SPACING = 8;
	
	/**
	 * How far above sea level the canopy's flat ground is. <br><br>
	 * 
	 * For vanilla overworld this equates to 100 (sea level 63),
	 * which is high enough that surface rules use the biome's normal blocks, IE not a beach,
	 * and wooded badlands get the dirt their trees grow on.
	 */
	private static final int CANOPY_HEIGHT_ABOVE_SEA_LEVEL = 37;
	/** room above the canopy's ground so tall trees (IE giant spruces or huge fungi) aren't cut off by the level's max height */
	private static final int CANOPY_MAX_TREE_HEIGHT = 64;
	/**
	 * How far below sea level the underwater canopy's flat ground is. <br>
	 * Vanilla coral reefs are at most about 8 blocks tall, so this leaves room for them to grow
	 * without being cut off by the water's surface.
	 */
	private static final int UNDERWATER_CANOPY_DEPTH_BELOW_SEA_LEVEL = 16;
	
	private static final Set<PlacedFeature> FEATURE_ERROR_LOGGED_SET = ConcurrentHashMap.newKeySet();
	
	
	private final ServerLevel serverLevel;
	private final ChunkGenerator chunkGenerator;
	
	/** contains every feature, not just trees, since MC uses the index when creating random numbers */
	private final List<FeatureSorter.StepFeatureData> featureDataByStepOrdinal;
	private final Set<PlacedFeature> treeFeatureSet = new HashSet<>();
	/** small plants that sit on the ground, IE grass, flowers, and seagrass */
	private final Set<PlacedFeature> groundCoverFeatureSet = new HashSet<>();
	/**
	 * Coral reefs, these are solid and large enough to be seen at lower detail levels
	 * so they're generated alongside trees.
	 */
	private final Set<PlacedFeature> coralFeatureSet = new HashSet<>();
	
	private final ConcurrentHashMap<Holder<Biome>, DhTreeCanopy> treeCanopyByBiome = new ConcurrentHashMap<>();
	/** the Y level the canopy will be generated at */
	private final int treeCanopyGenHeight;
	
	private final ConcurrentHashMap<Holder<Biome>, DhTreeCanopy> underwaterCanopyByBiome = new ConcurrentHashMap<>();
	/** the Y level the underwater canopy will be generated at */
	private final int underwaterCanopyGenHeight;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	/**
	 * @param levelMinY the lowest block position in the level
	 * @param levelHeight how many blocks tall the level is
	 */
	public DhRoughFeatureGenerator(ServerLevel serverLevel, ChunkGenerator chunkGenerator, int levelMinY, int levelHeight)
	{
		this.serverLevel = serverLevel;
		this.chunkGenerator = chunkGenerator;
		
		this.treeCanopyGenHeight = getTreeCanopyGenHeight(chunkGenerator.getSeaLevel(), levelMinY, levelHeight);
		// at least 1 block above the min height so there can be a ground block
		this.underwaterCanopyGenHeight = Math.max(chunkGenerator.getSeaLevel() - UNDERWATER_CANOPY_DEPTH_BELOW_SEA_LEVEL, levelMinY + 1);
		
		// this must match ChunkGenerator's constructor, otherwise trees will be in different positions
		//noinspection deprecation // getBiomeGenerationSettings() is deprecated
		this.featureDataByStepOrdinal = FeatureSorter.buildFeaturesPerStep(
			List.copyOf(chunkGenerator.getBiomeSource().possibleBiomes()),
			(biome) -> chunkGenerator.getBiomeGenerationSettings(biome).features(),
			true);
		
		for (int stepOrdinal : TREE_WORLD_GEN_STEP_ORDINAL)
		{
			// skip features that don't include this world gen step
			if (stepOrdinal >= this.featureDataByStepOrdinal.size())
			{
				continue;
			}
			
			for (PlacedFeature placedFeature : this.featureDataByStepOrdinal.get(stepOrdinal).features())
			{
				if (featureContainsTree(placedFeature))
				{
					this.treeFeatureSet.add(placedFeature);
				}
				else if (getFeatureTypes(placedFeature).anyMatch(DhRoughFeatureGenerator::featureIsCoral))
				{
					this.coralFeatureSet.add(placedFeature);
				}
				else if (featureIsOnlyGroundCover(placedFeature))
				{
					this.groundCoverFeatureSet.add(placedFeature);
				}
			}
		}
	}
	private static int getTreeCanopyGenHeight(int seaLevel, int levelMinY, int levelHeight)
	{
		// Above sea level so the ground isn't underwater...
		int yAboveSurface = seaLevel + CANOPY_HEIGHT_ABOVE_SEA_LEVEL;
		// ...but low enough that tall trees fit in the level...
		yAboveSurface = Math.min(yAboveSurface, levelMinY + levelHeight - CANOPY_MAX_TREE_HEIGHT);
		// ...and at least 1 block above the min height so there can be a dirt base
		yAboveSurface = Math.max(yAboveSurface, levelMinY + 1);
		
		return yAboveSurface;
	}
	/** @return every feature MC may run when placing the given feature, including nested ones */
	private static Stream<Feature> getFeatureTypes(PlacedFeature placedFeature)
	{
		#if MC_VER <= MC_1_21_11
		return placedFeature.getFeatures().map((configuredFeature) -> configuredFeature.feature());
		#elif MC_VER <= MC_26_2_0
		return placedFeature.getFeatures().map((configuredFeature) -> configuredFeature.value().feature());
		#else
		return placedFeature.getFeatures().map((feature) -> feature.value());
		#endif
	}
	private static boolean featureContainsTree(PlacedFeature placedFeature)
	{ return getFeatureTypes(placedFeature).anyMatch(DhRoughFeatureGenerator::featureIsTree); }
	/** also includes tree sized objects */
	private static boolean featureIsTree(Feature feature)
	{
		if (feature instanceof TreeFeature
			|| feature instanceof AbstractHugeMushroomFeature
			|| feature instanceof HugeFungusFeature
			|| feature instanceof ChorusPlantFeature
			|| feature instanceof SpikeFeature // ice spikes
		)
		{
			return true;
		}
		
		// coral trees are handled separately since they're underwater, see featureIsCoral()
		if (feature instanceof CoralTreeFeature)
		{
			return false;
		}
		
		// try to catch mods added tree types 
		return 
			!feature.getClass().getName().startsWith("net.minecraft.")
			&& feature.getClass().getSimpleName().toLowerCase(Locale.ROOT).contains("tree");
	}
	/** every feature MC runs for this placed feature must be ground cover, otherwise it may place something larger */
	private static boolean featureIsOnlyGroundCover(PlacedFeature placedFeature)
	{ return getFeatureTypes(placedFeature).allMatch(DhRoughFeatureGenerator::featureIsGroundCover); }
	/**
	 * Ground cover is placed with single blocks (IE grass, flowers, and berry bushes)
	 * or single block wide columns (IE kelp, sugar cane, and cactus),
	 * selectors and patches are included since they only choose where/which blocks are placed.
	 */
	private static boolean featureIsGroundCover(Feature feature)
	{
		if (feature instanceof SimpleBlockFeature
			|| feature instanceof BlockColumnFeature
			|| feature instanceof RandomSelectorFeature
			|| feature instanceof SimpleRandomSelectorFeature)
		{
			return true;
		}
		
		// MC 26.1 replaced random patches with placement modifiers
		// and MC 26.3 replaced seagrass and kelp with simple blocks and block columns
		#if MC_VER <= MC_1_21_11
		return feature instanceof RandomPatchFeature
			|| feature instanceof SeagrassFeature
			|| feature instanceof KelpFeature;
		#elif MC_VER <= MC_26_1_2
		return feature instanceof SeagrassFeature
			|| feature instanceof KelpFeature;
		#elif MC_VER <= MC_26_2_0
		return feature instanceof SeagrassFeature
			|| feature instanceof KelpFeature
			|| feature instanceof WeightedRandomSelectorFeature;
		#else
		return feature instanceof WeightedRandomSelectorFeature;
		#endif
	}
	private static boolean featureIsCoral(Feature feature)
	{
		// MC 26.3 removed the shared coral parent class and replaced coral mushrooms with cuboids,
		// the cuboids don't need to be checked since they're in the same placed feature as the coral trees and claws
		#if MC_VER <= MC_26_2_0
		return feature instanceof CoralFeature;
		#else
		return feature instanceof CoralTreeFeature
			|| feature instanceof CoralClawFeature;
		#endif
	}
	
	//endregion
	
	
	
	//============//
	// real trees //
	//============//
	//region
	
	/** 
	 * Adds trees to the given level for every chunk in the given area. <br>
	 * Trees can extend outside their chunk, so an extra chunk should be included on each side.
	 *
	 * @param includeGroundCover if true grass, flowers, etc. will also be placed,
	 *                           this is slower and only useful for LODs that render block models.
	 */
	public void generateFeatures(
		DhRoughWorldGenLevel level,
		// positions are inclusive
		int minChunkX, int minChunkZ, 
		int maxChunkX, int maxChunkZ,
		boolean includeGroundCover)
	{
		this.generateFeatures(level,
			minChunkX, minChunkZ,
			maxChunkX, maxChunkZ,
			(feature) ->
			{
				return this.treeFeatureSet.contains(feature)
					|| this.coralFeatureSet.contains(feature)
					|| (includeGroundCover && this.groundCoverFeatureSet.contains(feature));
			}
		);
	}
	/** @param featureFilter returns true for features that should be placed */
	private void generateFeatures(
		DhRoughWorldGenLevel level,
		// positions are inclusive
		int minChunkX, int minChunkZ,
		int maxChunkX, int maxChunkZ,
		Predicate<PlacedFeature> featureFilter)
	{
		WorldgenRandom worldGenRandom = new WorldgenRandom(new XoroshiroRandomSource(0L));
		DhRoughFeaturePlacer featurePlacer = new DhRoughFeaturePlacer(level, this.chunkGenerator);
		Set<Holder<Biome>> biomeSet = new HashSet<>();
		
		for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++)
		{
			for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++)
			{
				int minBlockX = chunkX * LodUtil.CHUNK_WIDTH;
				int minBlockZ = chunkZ * LodUtil.CHUNK_WIDTH;
				
				// Get the biomes present in this chunk.
				// This is needed so we can confirm the world gen feature
				// should run for said biome.
				biomeSet.clear();
				for (int x = 0; x <= LodUtil.CHUNK_WIDTH; x += BIOME_SAMPLE_BLOCK_SPACING)
				{
					for (int z = 0; z <= LodUtil.CHUNK_WIDTH; z += BIOME_SAMPLE_BLOCK_SPACING)
					{
						biomeSet.add(level.getSurfaceBiome(minBlockX + x, minBlockZ + z));
					}
				}
				
				this.generateFeaturesInChunk(level, featurePlacer, worldGenRandom, biomeSet, minBlockX, minBlockZ, featureFilter);
			}
		}
	}
	/** this is based on ChunkGenerator.applyBiomeDecoration() */
	private void generateFeaturesInChunk(
		DhRoughWorldGenLevel level, DhRoughFeaturePlacer featurePlacer, WorldgenRandom random,
		Set<Holder<Biome>> biomeSet, int minBlockX, int minBlockZ,
		Predicate<PlacedFeature> featureFilter)
	{
		BlockPos origin = new BlockPos(minBlockX, level.getMinY(), minBlockZ);
		long decorationSeed = random.setDecorationSeed(level.getSeed(), minBlockX, minBlockZ);
		
		for (int stepOrdinal : TREE_WORLD_GEN_STEP_ORDINAL)
		{
			if (stepOrdinal >= this.featureDataByStepOrdinal.size())
			{
				continue;
			}
			FeatureSorter.StepFeatureData stepFeatureData = this.featureDataByStepOrdinal.get(stepOrdinal);
			
			// features are sorted since MC generates them in order
			IntRBTreeSet featureIndexes = new IntRBTreeSet();
			for (Holder<Biome> biome : biomeSet)
			{
				for (PlacedFeature feature : this.getFeatures(biome, stepOrdinal, featureFilter))
				{
					featureIndexes.add(stepFeatureData.indexMapping().applyAsInt(feature));
				}
			}
			
			for (int featureIndex : featureIndexes)
			{
				PlacedFeature feature = stepFeatureData.features().get(featureIndex);
				random.setFeatureSeed(decorationSeed, featureIndex, stepOrdinal);
				try
				{
					featurePlacer.placeWithBiomeCheck(feature, random, origin);
				}
				catch (Exception e)
				{
					// the placer may still have positions queued from the failed feature
					featurePlacer.reset();
					
					// only log errors for each feature once to prevent spam.
					if (FEATURE_ERROR_LOGGED_SET.add(feature))
					{
						LOGGER.warn("Unable to generate rough feature [" + feature + "], some may be missing from distant LODs until their chunks are generated. This error will only be logged once. Error: [" + e.getMessage() + "].", e);
					}
				}
			}
		}
	}
	private List<PlacedFeature> getFeatures(Holder<Biome> biome, int stepOrdinal, Predicate<PlacedFeature> featureFilter)
	{
		//noinspection deprecation // getBiomeGenerationSettings() is deprecated
		List<HolderSet<PlacedFeature>> biomeFeatures = this.chunkGenerator.getBiomeGenerationSettings(biome).features();
		if (stepOrdinal >= biomeFeatures.size())
		{
			return List.of();
		}
		
		ArrayList<PlacedFeature> featureList = new ArrayList<>();
		for (Holder<PlacedFeature> feature : biomeFeatures.get(stepOrdinal))
		{
			if (featureFilter.test(feature.value()))
			{
				featureList.add(feature.value());
			}
		}
		return featureList;
	}
	
	//endregion
	
	
	
	//================//
	// biome canopies //
	//================//
	//region
	
	/** 
	 * @param groundBlockGetter returns the surface block for a biome at a given position
	 * @return null if the biome doesn't have any trees 
	 */
	@Nullable
	public DhRoughFeatureGenerator.DhTreeCanopy getCanopy(Holder<Biome> biome, IGroundBlockGetter groundBlockGetter)
	{
		DhTreeCanopy canopy = this.treeCanopyByBiome.get(biome);
		if (canopy == null)
		{
			canopy = this.treeCanopyByBiome.computeIfAbsent(biome,
				(key) -> this.createCanopy(key, groundBlockGetter, this.treeCanopyGenHeight, this.treeFeatureSet::contains));
		}
		return (canopy != DhTreeCanopy.EMPTY) ? canopy : null;
	}
	/**
	 * Same as {@link #getCanopy} but for features that grow underwater, IE coral. <br>
	 * The canopy's ground is {@link #UNDERWATER_CANOPY_DEPTH_BELOW_SEA_LEVEL} blocks below sea level,
	 * so features may need to be clipped if the real water is shallower.
	 *
	 * @param groundBlockGetter returns the underwater surface block for a biome at a given position
	 * @return null if the biome doesn't have any coral
	 */
	@Nullable
	public DhRoughFeatureGenerator.DhTreeCanopy getUnderwaterCanopy(Holder<Biome> biome, IGroundBlockGetter groundBlockGetter)
	{
		DhTreeCanopy canopy = this.underwaterCanopyByBiome.get(biome);
		if (canopy == null)
		{
			canopy = this.underwaterCanopyByBiome.computeIfAbsent(biome,
				(key) -> this.createCanopy(key, groundBlockGetter, this.underwaterCanopyGenHeight, this.coralFeatureSet::contains));
		}
		return (canopy != DhTreeCanopy.EMPTY) ? canopy : null;
	}
	/**
	 * @param canopyGenHeight what height the canopy should be generated at
	 * @param featureFilter returns true for features that should be placed
	 */
	private DhTreeCanopy createCanopy(
		Holder<Biome> biome, IGroundBlockGetter groundBlockGetter,
		int canopyGenHeight, Predicate<PlacedFeature> featureFilter)
	{
		boolean hasFeatures = false;
		for (int stepOrdinal : TREE_WORLD_GEN_STEP_ORDINAL)
		{
			hasFeatures |= !this.getFeatures(biome, stepOrdinal, featureFilter).isEmpty();
		}
		if (!hasFeatures)
		{
			// returning an empty value makes the dictionary check easier than dealing with nulls
			return DhTreeCanopy.EMPTY;
		}
		
		
		// flat terrain that only has this biome
		DhRoughWorldGenLevel level = new DhRoughWorldGenLevel(
			this.serverLevel, this.chunkGenerator.getSeaLevel(),
			(blockX, blockZ) -> canopyGenHeight,
			new WorldgenRandom(new XoroshiroRandomSource(0L)));
		level.setTreeSettings(
			(quartX, quartY, quartZ) -> biome,
			(blockX, blockZ, yAboveSurface) -> groundBlockGetter.getGround(biome, blockX, blockZ, yAboveSurface));
		
		// generate features for the whole canopy area
		int widthInChunks = DhTreeCanopy.WIDTH_IN_BLOCKS / LodUtil.CHUNK_WIDTH;
		this.generateFeatures(level,
			0, 0,
			widthInChunks - 1, widthInChunks - 1,
			featureFilter);
		
		
		// wrap trees that went over the edge
		// so there aren't gaps when this is repeated
		level.wrapPlacedBlocks(DhTreeCanopy.WIDTH_IN_BLOCKS);
		
		return new DhTreeCanopy(DhRoughBlockColumn.createColumnByBlockPosFromPlacedBlocks(level));
	}
	
	//endregion
	
	
	
	//================//
	// helper classes //
	//================//
	//region
	
	@FunctionalInterface
	public interface IGroundBlockGetter
	{
		/** @param yAboveSurface the block position directly above the surface */
		BlockState getGround(Holder<Biome> biome, int blockX, int blockZ, int yAboveSurface);
	}
	
	/** A repeating area of trees, created on flat ground. */
	public static final class DhTreeCanopy
	{
		/** used for biomes that don't have trees */
		private static final DhTreeCanopy EMPTY = new DhTreeCanopy(new Dh2DPosObjectMap<>());
		
		/** must be a power of 2 and a multiple of 16 */
		private static final int WIDTH_IN_BLOCKS = 128;
		
		private final Dh2DPosObjectMap<DhRoughBlockColumn> blockColumnByBlockPos;
		
		
		
		//=============//
		// constructor //
		//=============//
		//region constructor
		
		private DhTreeCanopy(Dh2DPosObjectMap<DhRoughBlockColumn> blockColumnByBlockPos)
		{ this.blockColumnByBlockPos = blockColumnByBlockPos; }
		
		//endregion constructor
		
		
		
		/** 
		 * @return null if there aren't any trees in this column. 
		 *         Heights are relative to the canopy's flat ground,
		 *         use {@link DhRoughBlockColumn#yAboveSurface} to move them onto the real surface's height.
		 */
		@Nullable
		public DhRoughBlockColumn getBlockColumn(int blockX, int blockZ)
		{
			// offset each tile so there isn't an obvious grid
			int tileX = Math.floorDiv(blockX, WIDTH_IN_BLOCKS);
			int tileZ = Math.floorDiv(blockZ, WIDTH_IN_BLOCKS);
			long hash = (tileX * 341873128712L + tileZ * 132897987541L) * 0x9E3779B97F4A7C15L;
			int offsetX = (int) (hash >>> 57);
			int offsetZ = (int) (hash >>> 50);
			
			int requestBlockX = (blockX + offsetX) & (WIDTH_IN_BLOCKS - 1);
			int requestBlockZ = (blockZ + offsetZ) & (WIDTH_IN_BLOCKS - 1);
			return this.blockColumnByBlockPos.get(requestBlockX, requestBlockZ);
		}
	}
	
	/** wraps MC's feature placement, which moved to a separate class in MC 26.3 */
	private static final class DhRoughFeaturePlacer
	{
		private final DhRoughWorldGenLevel level;
		private final ChunkGenerator chunkGenerator;
		#if MC_VER > MC_26_2_0
		private FeaturePlacer featurePlacer;
		#endif
		
		
		
		public DhRoughFeaturePlacer(DhRoughWorldGenLevel level, ChunkGenerator chunkGenerator)
		{
			this.level = level;
			this.chunkGenerator = chunkGenerator;
			this.reset();
		}
		
		/** should be called if placing a feature failed */
		public void reset()
		{
			#if MC_VER > MC_26_2_0
			this.featurePlacer = new FeaturePlacer(this.level, this.chunkGenerator);
			#endif
		}
		
		public void placeWithBiomeCheck(PlacedFeature feature, RandomSource random, BlockPos origin)
		{
			#if MC_VER <= MC_26_2_0
			feature.placeWithBiomeCheck(this.level, this.chunkGenerator, random, origin);
			#else
			this.featurePlacer.placeWithBiomeCheck(feature, random, origin);
			#endif
		}
	}
	
	//endregion
	
	
	
}
#endif
