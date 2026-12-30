package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.height;

#if MC_VER <= MC_1_18_2

/** 
 * this only works for MC 1.19.2 and newer
 * since older versions don't have the necessary
 * "RandomState" and "DensityFunction" MC objects.
 */
public class DhRoughSurfaceHeightFinder { }

#else

import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;

import com.seibel.distanthorizons.core.util.objects.Reference;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.RandomState;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

#if MC_VER <= MC_26_2_0
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

import java.util.TreeMap;
#else
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
#endif

#if MC_VER <= MC_1_19_2
import net.minecraft.core.Registry;
#elif MC_VER <= MC_26_2_0
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
#endif

/**
 * Quickly finds the terrain height for individual block columns. <br><br>
 *
 * If possible this uses the density MC calculates before carving out caves (named "sloped_cheese").
 * That density is much faster to sample and, since cave openings aren't included,
 * doesn't create random holes in the surface.
 * If that isn't available the world's final density is used instead.
 */
public final class DhRoughSurfaceHeightFinder
{
	public static final DhLogger LOGGER = new DhLoggerBuilder()
		.name("LOD World Gen - Rough Surface Height")
		.fileLevelConfig(Config.Common.Logging.logWorldGenEventToFile)
		.build();
	
	private static final String CAVELESS_DENSITY_PATH_NAME = "sloped_cheese";
	/** the end of the registry path MC uses for terrain density before caves are added */
	private static final String CAVELESS_DENSITY_PATH_SUFFIX = "/" + CAVELESS_DENSITY_PATH_NAME;
	
	/** 
	 * Measured in blocks. 
	 * Matches the height of MC's overworld noise cells. 
	 */
	private static final int MIN_STEP = 8;
	/** measured in blocks */
	private static final int SMALL_CELL_HEIGHT = 4;
	/** measured in blocks */
	private static final int MAX_STEP = 64;
	/**
	 * Caveless density decreases roughly linearly the farther up a position is from the ground,
	 * so we can take larger steps when the density is low. <br>
	 * Smaller numbers are faster but may skip over thin overhangs and peaks.
	 */
	private static final float DENSITY_PER_STEP = 0.5f;
	
	// validation compares a (width * width) grid of columns
	private static final int VALIDATION_DATAPOINT_COUNT = 8;
	private static final int VALIDATION_BLOCK_SPACING = 1024;
	/** 
	 * some deviation is expected since cave openings
	 * are only present in the final density
	 */
	private static final int VALIDATION_MAX_BLOCK_HEIGHT_DEVIATION = 8;
	/** vanilla worlds are generally below 0.05 */
	private static final double VALIDATION_MAX_DEVIATING_PERCENT = 0.2;
	
	
	
	private final int minHeightInclusive;
	/** the highest position (inclusive) that will be sampled */
	private final int topSampleY;
	
	private final DhRoughSurfaceDensitySampler densitySampler;
	/** if false {@link DhRoughSurfaceHeightFinder#densitySampler} is using the world's final density */
	public final boolean usingCavelessDensity;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	public DhRoughSurfaceHeightFinder(ServerLevel serverLevel, RandomState randomState, int minHeightInclusive, int maxHeightExclusive)
	{
		this.minHeightInclusive = minHeightInclusive;
		// keep samples aligned to MC's noise cells
		this.topSampleY = Math.max(minHeightInclusive, Math.floorDiv(maxHeightExclusive, MIN_STEP) * MIN_STEP - MIN_STEP);
		
		#if MC_VER <= MC_26_2_0
		DensityFunction finalDensity = randomState.router().finalDensity();
		#else
		DensityFunction finalDensity = randomState.router.finalDensity();
		#endif
		
		DhRoughSurfaceDensitySampler finalSampler = new DhRoughSurfaceDensitySampler(randomState, finalDensity);
		DhRoughSurfaceDensitySampler cavelessSampler = this.tryCreateCavelessSampler(serverLevel, randomState, finalDensity, finalSampler);
		
		this.usingCavelessDensity = (cavelessSampler != null);
		this.densitySampler = this.usingCavelessDensity ? cavelessSampler : finalSampler;
	}
	
	/** @return null if the world doesn't have a usable caveless density */
	@Nullable
	private DhRoughSurfaceDensitySampler tryCreateCavelessSampler(
		ServerLevel serverLevel, // MC 26.2 and older
		RandomState randomState, DensityFunction finalDensity, // MC 26.3 and newer (pre-processor may be needed here in the future, but for now it's fine)
		DhRoughSurfaceDensitySampler finalSampler)
	{
		try
		{
			// multiple samplers may be returned depending on how MC's world gen handles things
			Map<String, DhRoughSurfaceDensitySampler> candidateSamplerByName;
			#if MC_VER <= MC_26_2_0
			candidateSamplerByName = createCavelessSamplerCandidates(serverLevel);
			#else
			candidateSamplerByName = createCavelessSamplerCandidates(randomState, finalDensity);
			#endif
			
			if (candidateSamplerByName.isEmpty())
			{
				LOGGER.info("No caveless density candidates found, using final density.");
				return null;
			}
			
			// find the first validation function that is close to the final's surface heights
			int[] finalHeights = this.findValidationHeights(finalSampler, false);
			for (Map.Entry<String, DhRoughSurfaceDensitySampler> entry : candidateSamplerByName.entrySet())
			{
				int[] cavelessHeights = this.findValidationHeights(entry.getValue(), true);
				if (this.heightsMatch(cavelessHeights, finalHeights))
				{
					//LOGGER.debug("Using caveless density [" + entry.getKey() + "].");
					return entry.getValue();
				}
			}
			
			LOGGER.info("Caveless density doesn't match the world's terrain, using slower final density.");
			return null;
		}
		catch (Exception e)
		{
			LOGGER.warn("Unable to use caveless density, using slower final density. Error: [" + e.getMessage() + "].", e);
			return null;
		}
	}
	
	//endregion
	
	
	
	//==========================//
	// caveless density finding //
	//==========================//
	//region caveless density finding
	
	// MC 26.2.0 and older //
	//region MC 26.2.0 and older
	#if MC_VER <= MC_26_2_0
	
	/** 
	 * MC 26.2 and older remove the registry keys from every density function
	 * when {@link RandomState} wires up the world's noise
	 * (keyed holders are replaced with direct ones),
	 * so the caveless density can't be found by walking the final density. <br>
	 * Instead every registered caveless density is wired the same way the world's final density was,
	 * and validation determines which one (if any) matches the world's terrain.
	 *
	 * @return the candidate samplers, keyed by their density function's registry name
	 */
	@SuppressWarnings("deprecation") // some MC world gen methods are deprecated
	private static Map<String, DhRoughSurfaceDensitySampler> createCavelessSamplerCandidates(ServerLevel serverLevel)
	{
		Map<String, DhRoughSurfaceDensitySampler> samplerByName = new LinkedHashMap<>();
		
		// other generators (IE superflat) don't have any noise to sample
		ChunkGenerator chunkGenerator = serverLevel.getChunkSource().getGenerator();
		if (!(chunkGenerator instanceof NoiseBasedChunkGenerator))
		{
			return samplerByName;
		}
		
		NoiseGeneratorSettings noiseSettings = ((NoiseBasedChunkGenerator) chunkGenerator).generatorSettings().value();
		
		RegistryAccess registryAccess = serverLevel.registryAccess();
		
		#if MC_VER <= MC_1_19_2
		Registry<NormalNoise.NoiseParameters> noiseParams = registryAccess.registryOrThrow(Registry.NOISE_REGISTRY);
		#else
		HolderGetter<NormalNoise.NoiseParameters> noiseParams = registryAccess.lookupOrThrow(Registries.NOISE);
		#endif
		
		for (Map.Entry<String, DensityFunction> densityNamePair : getRegisteredCavelessDensities(registryAccess).entrySet())
		{
			String densityName = densityNamePair.getKey();
			DensityFunction finalDensity = densityNamePair.getValue();
			
			
			// RandomState only wires its router, so put the caveless density in place of the final density;
			// using the world's own settings and seed means the noise will match the world's noise
			NoiseRouter router = noiseSettings.noiseRouter();
			NoiseRouter cavelessRouter = new NoiseRouter(
				router.barrierNoise(), router.fluidLevelFloodednessNoise(), router.fluidLevelSpreadNoise(), router.lavaNoise(),
				router.temperature(), router.vegetation(), router.continents(), router.erosion(), router.depth(), router.ridges(),
				#if MC_VER <= MC_1_21_8
				router.initialDensityWithoutJaggedness(),
				#else
				router.preliminarySurfaceLevel(),
				#endif
				finalDensity,
				router.veinToggle(), router.veinRidged(), router.veinGap());
			
			NoiseGeneratorSettings cavelessSettings = new NoiseGeneratorSettings(
				noiseSettings.noiseSettings(), noiseSettings.defaultBlock(), noiseSettings.defaultFluid(),
				cavelessRouter,
				noiseSettings.surfaceRule(), noiseSettings.spawnTarget(), noiseSettings.seaLevel(),
				noiseSettings.disableMobGeneration(), noiseSettings.aquifersEnabled(), noiseSettings.oreVeinsEnabled(), noiseSettings.useLegacyRandomSource());
			
			RandomState cavelessRandomState = RandomState.create(cavelessSettings, noiseParams, serverLevel.getSeed());
			
			samplerByName.put(
				densityName, 
				new DhRoughSurfaceDensitySampler(cavelessRandomState, cavelessRandomState.router().finalDensity())
			);
		}
		
		return samplerByName;
	}
	
	/** @return the un-wired caveless densities, sorted by name */
	private static Map<String, DensityFunction> getRegisteredCavelessDensities(RegistryAccess registryAccess)
	{
		Map<String, DensityFunction> densityByName = new TreeMap<>();
		
		#if MC_VER <= MC_1_19_2
		registryAccess.registryOrThrow(Registry.DENSITY_FUNCTION_REGISTRY).entrySet().forEach((entry) ->
		{
			if (entry.getKey().location().getPath().endsWith(CAVELESS_DENSITY_PATH_SUFFIX))
			{
				densityByName.put(entry.getKey().location().toString(), entry.getValue());
			}
		});
		#else
		HolderLookup.RegistryLookup<DensityFunction> densityLookup = registryAccess.lookupOrThrow(Registries.DENSITY_FUNCTION);
		densityLookup.listElements().forEach((holder) ->
		{
			#if MC_VER <= MC_1_21_10
			String name = holder.key().location().toString();
			#else
			String name = holder.key().identifier().toString();
			#endif
			
			if (name.endsWith(CAVELESS_DENSITY_PATH_SUFFIX))
			{
				densityByName.put(name, holder.value());
			}
		});
		#endif
		
		return densityByName;
	}
	
	#endif
	//endregion MC 26.2.0 and older
	
	
	// MC 26.3.0 //
	//region MC 26.3.0
	#if MC_VER <= MC_26_2_0
	#else
	
	/** @return a Map to match the other MC versions' signature */
	private static Map<String, DhRoughSurfaceDensitySampler> createCavelessSamplerCandidates(RandomState randomState, DensityFunction finalDensity)
	{
		Map<String, DhRoughSurfaceDensitySampler> samplerByName = new LinkedHashMap<>();
		
		DensityFunction cavelessDensity = findCavelessDensity(finalDensity);
		if (cavelessDensity != null)
		{
			samplerByName.put(CAVELESS_DENSITY_PATH_NAME, new DhRoughSurfaceDensitySampler(randomState, cavelessDensity));
		}
		
		return samplerByName;
	}
	/** 
	 * Only returns a density if it's used by the given final density,
	 * that way we don't use a different dimension's terrain.
	 */
	@Nullable
	private static DensityFunction findCavelessDensity(DensityFunction finalDensity)
	{
		Set<DensityFunction> visitedDensitySet = Collections.newSetFromMap(new IdentityHashMap<>());
		Reference<DensityFunction> foundDensityRef = new Reference<>();
		
		visitDensityRecursively(finalDensity, visitedDensitySet, foundDensityRef);
		return foundDensityRef.value;
	}
	private static DensityFunction visitDensityRecursively(DensityFunction input, Set<DensityFunction> visited, Reference<DensityFunction> foundCavelessDensityRef)
	{
		// we found what we were looking for, stop searching
		if (foundCavelessDensityRef.value != null)
		{
			return input;
		}
		
		DensityFunction densityFunction = input;
		if (input instanceof DensityFunctions.HolderHolder densityFolder)
		{
			densityFunction = densityFolder.function().value();
			
			boolean isCaveless = densityFolder
				.function()
				.unwrapKey()
				.map((key) -> key.identifier().getPath().endsWith(CAVELESS_DENSITY_PATH_SUFFIX))
				.orElse(false);
			if (isCaveless)
			{
				// we found the function we're looking for
				foundCavelessDensityRef.value = densityFunction;
				return input;
			}
		}
		
		// check each child density function once recursively
		if (visited.add(densityFunction))
		{
			// nothing is actually re-written, this is just the only way to access a function's children
			densityFunction.rewriteChildren((child) -> visitDensityRecursively(child, visited, foundCavelessDensityRef));
		}
		return input;
	}
	
	#endif
	//endregion MC 26.3.0
	
	//endregion caveless density finding
	
	
	
	//============//
	// validation //
	//============//
	//region
	
	/** 
	 * Samples a sparse grid of columns spread across the world, 
	 * used to confirm a caveless density matches the world's final density. 
	 */
	private int[] findValidationHeights(DhRoughSurfaceDensitySampler sampler, boolean isCavelessDensity)
	{
		int[] heights = new int[VALIDATION_DATAPOINT_COUNT * VALIDATION_DATAPOINT_COUNT];
		
		sampler.createThreadLocal();
		try
		{
			for (int x = 0; x < VALIDATION_DATAPOINT_COUNT; x++)
			{
				for (int z = 0; z < VALIDATION_DATAPOINT_COUNT; z++)
				{
					int blockX = (x - (VALIDATION_DATAPOINT_COUNT / 2)) * VALIDATION_BLOCK_SPACING;
					int blockZ = (z - (VALIDATION_DATAPOINT_COUNT / 2)) * VALIDATION_BLOCK_SPACING;
					heights[(x * VALIDATION_DATAPOINT_COUNT) + z] = this.findYAboveSurface(sampler, isCavelessDensity, blockX, blockZ);
				}
			}
		}
		finally
		{
			sampler.removeThreadLocal();
		}
		
		return heights;
	}
	
	/** 
	 * Datapacks and other dimensions can heavily modify the caveless density before using it
	 * (IE The End uses it to separate the islands), in which case it can't be used on its own.
	 */
	private boolean heightsMatch(int[] cavelessHeights, int[] finalHeights)
	{
		int comparedCount = 0;
		int deviatingCount = 0;
		
		for (int i = 0; i < finalHeights.length; i++)
		{
			int cavelessHeight = cavelessHeights[i];
			int finalHeight = finalHeights[i];
			if (cavelessHeight == this.minHeightInclusive
				&& finalHeight == this.minHeightInclusive)
			{
				// empty columns don't tell us anything
				continue;
			}
			
			comparedCount++;
			if (Math.abs(cavelessHeight - finalHeight) > VALIDATION_MAX_BLOCK_HEIGHT_DEVIATION)
			{
				deviatingCount++;
			}
		}
		
		LOGGER.debug("Caveless density deviated in [" + deviatingCount + "] of [" + comparedCount + "] columns.");
		return comparedCount != 0
			&& deviatingCount <= (comparedCount * VALIDATION_MAX_DEVIATING_PERCENT);
	}
	
	//endregion
	
	
	
	//==============//
	// thread local //
	//==============//
	//region
	
	/** must be called before {@link DhRoughSurfaceHeightFinder#findYAboveSurface(int, int)} */
	public void createThreadLocal() { this.densitySampler.createThreadLocal(); }
	public void removeThreadLocal() { this.densitySampler.removeThreadLocal(); }
	
	//endregion
	
	
	
	//================//
	// height finding //
	//================//
	//region
	
	/** 
	 * @return the block position directly above the highest solid block,
	 *         or the level's min height if the column is empty
	 */
	public int findYAboveSurface(int blockX, int blockZ)
	{ return this.findYAboveSurface(this.densitySampler, this.usingCavelessDensity, blockX, blockZ); }
	
	private int findYAboveSurface(
		DhRoughSurfaceDensitySampler sampler, boolean isCavelessDensity, 
		int blockX, int blockZ)
	{
		int airY = this.topSampleY;
		float airDensity = sampler.sampleValue(blockX, airY, blockZ);
		if (airDensity > 0)
		{
			return airY + MIN_STEP;
		}
		
		
		// march down until we hit something solid
		while (airY > this.minHeightInclusive)
		{
			int step = MIN_STEP;
			if (isCavelessDensity)
			{
				// caveless densities have slightly different rules for their stepping
				step = getCavelessDensityStep(airDensity);
			}
			
			int y = Math.max(this.minHeightInclusive, airY - step);
			float density = sampler.sampleValue(blockX, y, blockZ);
			if (density <= 0)
			{
				airY = y;
				airDensity = density;
				continue;
			}
			
			
			// if we took a large step, march back up to find the surface
			while (y + MIN_STEP < airY)
			{
				int aboveY = y + MIN_STEP;
				float aboveDensity = sampler.sampleValue(blockX, aboveY, blockZ);
				if (aboveDensity <= 0)
				{
					airY = aboveY;
					airDensity = aboveDensity;
					break;
				}
				
				y = aboveY;
				density = aboveDensity;
			}
			
			// some dimensions (IE The End) have noise cells that are half as tall
			if (!isCavelessDensity
				&& airY - y > SMALL_CELL_HEIGHT)
			{
				int middleY = y + SMALL_CELL_HEIGHT;
				float middleDensity = sampler.sampleValue(blockX, middleY, blockZ);
				if (middleDensity > 0)
				{
					y = middleY;
					density = middleDensity;
				}
				else
				{
					airY = middleY;
					airDensity = middleDensity;
				}
			}
			
			// MC interpolates density between noise cells,
			// so we can estimate where the surface is without any additional samples
			int cellHeight = airY - y;
			int solidBlockCount = (int) Math.ceil(cellHeight * (density / (density - airDensity)));
			return y + Math.min(solidBlockCount, cellHeight);
		}
		
		// nothing here
		return this.minHeightInclusive;
	}
	/** 
	 * See {@link #DENSITY_PER_STEP} for information about how caveless noise differs.
	 * 
	 * @param airDensity should be zero or negative
	 */
	private static int getCavelessDensityStep(float airDensity)
	{
		int stepCount = 1 + (int) Math.min(-airDensity / DENSITY_PER_STEP, MAX_STEP);
		return Math.min(stepCount * MIN_STEP, MAX_STEP);
	}
	
	//endregion
	
	
	
}
#endif
