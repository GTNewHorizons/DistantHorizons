package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.structures;

#if MC_VER <= MC_1_18_2

/** this only works for MC 1.19.2 and newer */
public class DhRoughStructureGenerator { }

#else

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen.RoughChunkGeneratorWrapper;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen.DhRoughWorldGenLevel;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.height.DhRoughHeightMap;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

#if MC_VER > MC_1_19_2
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
#endif

#if MC_VER > MC_26_2_0
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
#endif

/**
 * Finds and generates structures without needing chunks. <br><br>
 * 
 * MC decides where a structure goes based on the world seed, biome, and terrain height, 
 * all of which can be calculated for a single position. 
 * This means structures should be in the same position as the real one, 
 * although small details may be different.
 */
public final class DhRoughStructureGenerator
{
	private static final DhLogger LOGGER = new DhLoggerBuilder()
		.name("LOD World Gen - Rough Structures")
		.fileLevelConfig(Config.Common.Logging.logWorldGenEventToFile)
		.build();
	
	/** MC doesn't allow structures to go farther than this from where they start */
	private static final int MAX_STRUCTURE_CHUNK_RADIUS = 8;
	/** measured in blocks, some structures place blocks slightly outside their bounding box (IE netherrack around ruined portals) */
	private static final int BOUNDING_BOX_PADDING = 16;

	
	private final ServerLevel serverLevel;
	private final ChunkGenerator chunkGenerator;
	private final RandomState randomState;
	private final long levelSeed;
	private final StructureTemplateManager templateManager;
	private final DhRoughWorldGenLevel.IHeightGetter heightGetter;
	
	#if MC_VER > MC_1_19_2
	private final ChunkGeneratorStructureState structureState;
	#endif
	
	/** the lowest block position in the level */
	private final int levelMinY;
	/** the highest block position in the level */
	private final int levelMaxY;
	
	/** only contains structures that are visible on the surface */
	private final List<Holder<StructureSet>> surfaceStructureSetHolders;
	
	/** 
	 * Structure generation is slow,
	 * so we want to try re-using any structures we've already generated if possible.
	 */
	private final Cache<StructureKey, DhRoughStructure> dhStructureCache = CacheBuilder.newBuilder()
		.expireAfterAccess(2, TimeUnit.MINUTES)
		.maximumWeight(1_000_000)
		.weigher((StructureKey key, DhRoughStructure structure) -> structure.getBlockCount() + 100)
		.build();
	
	/** used to prevent logging the same broken structure over and over */
	private static final Set<String> LOGGED_STRUCTURE_NAME_SET = ConcurrentHashMap.newKeySet();
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	public DhRoughStructureGenerator(
		ServerLevel serverLevel, ChunkGenerator chunkGenerator, 
		DhRoughWorldGenLevel.IHeightGetter heightGetter)
	{
		this.serverLevel = serverLevel;
		this.chunkGenerator = chunkGenerator;
		this.heightGetter = heightGetter;
		
		#if MC_VER <= MC_1_19_2
		// MC 1.19.2 handles structure placement in the chunk generator
		this.randomState = serverLevel.getChunkSource().randomState();
		this.levelSeed = serverLevel.getSeed();
		List<Holder<StructureSet>> possibleStructureSets = chunkGenerator.possibleStructureSets().toList();
		#else
		this.structureState = serverLevel.getChunkSource().getGeneratorState();
		this.randomState = this.structureState.randomState();
		this.levelSeed = this.structureState.getLevelSeed();
		List<Holder<StructureSet>> possibleStructureSets = this.structureState.possibleStructureSets();
		#endif
		
		#if MC_VER <= MC_26_2_0
		this.templateManager = serverLevel.getServer().getStructureManager();
		#else
		this.templateManager = serverLevel.getStructureTemplateManager();
		#endif
		
		// if this logic ever needs changing, we should look at passing in a ServerLevelWrapper and using it instead
		#if MC_VER <= MC_1_21_1
		this.levelMinY = serverLevel.getMinBuildHeight();
		this.levelMaxY = serverLevel.getMaxBuildHeight() - 1;
		#else
		this.levelMinY = serverLevel.getMinY();
		this.levelMaxY = serverLevel.getMaxY();
		#endif
		
		// get the list of surface structures we can generate
		ArrayList<Holder<StructureSet>> surfaceSets = new ArrayList<>();
		for (Holder<StructureSet> structureSetHolder : possibleStructureSets)
		{
			// Skip stronghold generation.
			// Strongholds are listed as a surface structure even though they're underground
			// and finding them is very slow.
			boolean isStronghold = (structureSetHolder.value().placement() instanceof ConcentricRingsStructurePlacement);
			if (!isStronghold
				&& structureSetHolder.value().structures().stream().anyMatch((entry) -> isSurfaceStructure(entry.structure().value())))
			{
				surfaceSets.add(structureSetHolder);
			}
		}
		this.surfaceStructureSetHolders = surfaceSets;
	}
	private static boolean isSurfaceStructure(Structure structure) 
	{ return structure.step() == GenerationStep.Decoration.SURFACE_STRUCTURES; }
	
	//endregion
	
	
	
	//=================//
	// structure logic //
	//=================//
	//region
	
	/** 
	 * Finds every surface structure that may have blocks in the given area. 
	 * All positions are inclusive.
	 */
	public List<DhRoughStructure> getStructuresInBounds(int minBlockX, int minBlockZ, int maxBlockX, int maxBlockZ)
	{
		int minChunkX = (minBlockX >> 4) - MAX_STRUCTURE_CHUNK_RADIUS;
		int minChunkZ = (minBlockZ >> 4) - MAX_STRUCTURE_CHUNK_RADIUS;
		int maxChunkX = (maxBlockX >> 4) + MAX_STRUCTURE_CHUNK_RADIUS;
		int maxChunkZ = (maxBlockZ >> 4) + MAX_STRUCTURE_CHUNK_RADIUS;
		
		List<DhRoughStructure> structureList = new ArrayList<>();
		
		for (Holder<StructureSet> structureSetHolder : this.surfaceStructureSetHolders)
		{
			StructurePlacement placement = structureSetHolder.value().placement();
			if (placement instanceof RandomSpreadStructurePlacement spreadPlacement)
			{
				// there's only one possible chunk in each grid cell,
				// so we don't need to check every chunk
				int spacing = spreadPlacement.spacing();
				for (int cellX = Math.floorDiv(minChunkX, spacing); cellX <= Math.floorDiv(maxChunkX, spacing); cellX++)
				{
					for (int cellZ = Math.floorDiv(minChunkZ, spacing); cellZ <= Math.floorDiv(maxChunkZ, spacing); cellZ++)
					{
						ChunkPos chunkPos = spreadPlacement.getPotentialStructureChunk(this.levelSeed, cellX * spacing, cellZ * spacing);
						int chunkX = getChunkX(chunkPos);
						int chunkZ = getChunkZ(chunkPos);
						if (chunkX >= minChunkX && chunkX <= maxChunkX
							&& chunkZ >= minChunkZ && chunkZ <= maxChunkZ)
						{
							this.tryGenerateStructureAndAddToList(
								structureList, 
								structureSetHolder, chunkPos, 
								minBlockX, minBlockZ, maxBlockX, maxBlockZ
							);
						}
					}
				}
			}
			else
			{
				for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++)
				{
					for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++)
					{
						this.tryGenerateStructureAndAddToList(
							structureList, 
							structureSetHolder, new ChunkPos(chunkX, chunkZ),
							minBlockX, minBlockZ, maxBlockX, maxBlockZ
						);
					}
				}
			}
		}
		
		return structureList;
	}
	private void tryGenerateStructureAndAddToList(
		List<DhRoughStructure> structureList, 
		Holder<StructureSet> structureSetHolder, ChunkPos chunkPos,
		int minBlockX, int minBlockZ, 
		int maxBlockX, int maxBlockZ)
	{
		// should this chunk generate this structure?
		if (!this.isStructureChunkPos(structureSetHolder.value().placement(), chunkPos))
		{
			return;
		}
		
		DhRoughStructure structure = this.getOrGenerateStructure(structureSetHolder, chunkPos);
		
		// ignore structures outside our bounding box
		if (structure.intersects(minBlockX, minBlockZ, maxBlockX, maxBlockZ))
		{
			structureList.add(structure);
		}
	}
	private boolean isStructureChunkPos(StructurePlacement placement, ChunkPos chunkPos)
	{
		#if MC_VER <= MC_1_19_2
		return placement.isStructureChunk(this.chunkGenerator, this.randomState, this.levelSeed, getChunkX(chunkPos), getChunkZ(chunkPos));
		#else
		return placement.isStructureChunk(this.structureState, getChunkX(chunkPos), getChunkZ(chunkPos));
		#endif
	}
	private DhRoughStructure getOrGenerateStructure(Holder<StructureSet> structureSetHolder, ChunkPos chunkPos)
	{
		StructureKey key = new StructureKey(structureSetHolder.value(), chunkPos);
		try
		{
			// The cache only lets one thread generate a given key at a time,
			// any other threads requesting that same key will wait for the first to finish.
			// Different structures can be generated in parallel,
			// the same as vanilla's parallel world gen.
			return this.dhStructureCache.get(key, () -> this.generateStructure(structureSetHolder, chunkPos));
		}
		catch (ExecutionException e)
		{
			// shouldn't happen since generateStructure() catches its own exceptions,
			// but just in case
			this.logErrorOnce("structure set [" + getStructureRegisteredName(structureSetHolder) + "]", e);
			return DhRoughStructure.EMPTY;
		}
	}
	private DhRoughStructure generateStructure(Holder<StructureSet> structureSetHolder, ChunkPos chunkPos)
	{
		try
		{
			DhRoughHeightMap dhHeightMap = new DhRoughHeightMap(this.heightGetter, this.levelMinY);
			StructureStart structureStart = this.createStructureStart(structureSetHolder.value(), chunkPos, dhHeightMap);

			if (structureStart != null)
			{
				return this.placeStructure(structureStart, chunkPos, dhHeightMap);
			}
			else
			{
				return DhRoughStructure.EMPTY;
			}
		}
		catch (Exception e)
		{
			this.logErrorOnce("structure set [" + getStructureRegisteredName(structureSetHolder) + "]", e);
			return DhRoughStructure.EMPTY;
		}
	}
	
	/** 
	 * Decides which structure to use and where each of its pieces go. 
	 * 
	 * @return null if nothing can generate here 
	 */
	@Nullable
	private StructureStart createStructureStart(StructureSet structureSet, ChunkPos chunkPos, DhRoughHeightMap dhHeightMap)
	{
		ChunkGenerator roughChunkGenerator = new RoughChunkGeneratorWrapper(this.chunkGenerator, dhHeightMap);
		#if MC_VER > MC_26_2_0
		Climate.Sampler climateSampler = this.randomState.createClimateSampler(SamplerContext.builder().enableCaches().build());
		#endif
		
		
		// TODO move this inner code into a method or something so we don't have 2 layers of pre-processors
		#if MC_VER <= MC_26_3_0
		// this must match ChunkGenerator.createStructures()
		// otherwise we'd pick different structures
		ArrayList<StructureSet.StructureSelectionEntry> options = new ArrayList<>(structureSet.structures());
		WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
		random.setLargeFeatureSeed(this.levelSeed, getChunkX(chunkPos), getChunkZ(chunkPos));
		
		int totalWeight = 0;
		for (StructureSet.StructureSelectionEntry option : options)
		{
			totalWeight += option.weight();
		}
		
		while (!options.isEmpty())
		{
			int index = 0;
			if (structureSet.structures().size() > 1)
			{
				int choice = random.nextInt(totalWeight);
				for (StructureSet.StructureSelectionEntry option : options)
				{
					choice -= option.weight();
					if (choice < 0)
					{
						break;
					}
					index++;
				}
			}
			
			StructureSet.StructureSelectionEntry selected = options.remove(index);
			totalWeight -= selected.weight();
			
			Structure structure = selected.structure().value();
			#if MC_VER <= MC_1_21_3
			StructureStart start = structure.generate(
				this.serverLevel.registryAccess(),
				roughChunkGenerator, roughChunkGenerator.getBiomeSource(),
				this.randomState, this.templateManager, this.levelSeed,
				chunkPos, /*references*/ 0, this.serverLevel, structure.biomes()::contains);
			#elif MC_VER <= MC_26_2_0
			StructureStart start = structure.generate(
				selected.structure(), this.serverLevel.dimension(), this.serverLevel.registryAccess(),
				roughChunkGenerator, roughChunkGenerator.getBiomeSource(),
				this.randomState, this.templateManager, this.levelSeed,
				chunkPos, /*references*/ 0, this.serverLevel, structure.biomes()::contains);
			#else
			StructureStart start = structure.generate(
				selected.structure(), this.serverLevel.dimension(), this.serverLevel.registryAccess(),
				roughChunkGenerator, roughChunkGenerator.getBiomeSource(), climateSampler,
				this.randomState, this.templateManager, this.levelSeed,
				chunkPos, /*references*/ 0, this.serverLevel, structure.biomes()::contains);
			#endif
			if (start.isValid())
			{
				return isSurfaceStructure(structure) ? start : null;
			}
		}
		return null;
		#else
		StructureStart start = structureSet.tryGenerateStartInChunk(
			roughChunkGenerator, this.serverLevel.registryAccess(),
			this.structureState, chunkPos, this.serverLevel, 
			this.templateManager, this.serverLevel.dimension(), climateSampler);
		return (start != null && isSurfaceStructure(start.getStructure())) ? start : null;
		#endif
	}
	
	private DhRoughStructure placeStructure(StructureStart structureStart, ChunkPos chunkPos, DhRoughHeightMap dhHeightMap)
	{
		List<StructurePiece> structurePieceList = structureStart.getPieces();
		
		BoundingBox startBoundingBox = structureStart.getBoundingBox();
		// MC normally places one chunk at a time, but we want the whole thing
		BoundingBox placementBoundingBox = new BoundingBox(
			startBoundingBox.minX() - BOUNDING_BOX_PADDING, this.levelMinY + 1, startBoundingBox.minZ() - BOUNDING_BOX_PADDING,
			startBoundingBox.maxX() + BOUNDING_BOX_PADDING, this.levelMaxY, startBoundingBox.maxZ() + BOUNDING_BOX_PADDING);
		
		WorldgenRandom worldGenRandom = new WorldgenRandom(new LegacyRandomSource(0L));
		worldGenRandom.setLargeFeatureSeed(this.levelSeed, getChunkX(chunkPos), getChunkZ(chunkPos));
		
		StructureManager structureManager = this.serverLevel.structureManager();
		
		
		DhRoughStructure dhRoughStructure = DhRoughStructure.createWithoutBlocks(structureStart, placementBoundingBox);
		DhRoughWorldGenLevel dhWorldGenLevel = new DhRoughWorldGenLevel(
			this.serverLevel, this.chunkGenerator.getSeaLevel(),
			(blockX, blockZ) -> dhRoughStructure.getAdjustedYAboveSurface(blockX, blockZ, dhHeightMap.getYAboveSurface(blockX, blockZ)),
			worldGenRandom);
		
		
		
		// this is the same as StructureStart.placeInChunk()
		// except one broken piece won't prevent the rest from generating
		{
			BoundingBox firstBoundingBox = structurePieceList.get(0).getBoundingBox();
			BlockPos referenceBlockPos = new BlockPos(firstBoundingBox.getCenter().getX(), firstBoundingBox.minY(), firstBoundingBox.getCenter().getZ());
			
			for (StructurePiece structurePiece : structurePieceList)
			{
				try
				{
					structurePiece.postProcess(dhWorldGenLevel, structureManager, this.chunkGenerator, worldGenRandom, placementBoundingBox, chunkPos, referenceBlockPos);
				}
				catch (Exception e)
				{
					this.logErrorOnce("structure piece [" + structurePiece.getClass().getName() + "]", e);
				}
			}
		}
		
		try
		{
			structureStart
				.getStructure()
				.afterPlace(
					dhWorldGenLevel, structureManager, 
					this.chunkGenerator, 
					worldGenRandom, placementBoundingBox, 
					chunkPos, new PiecesContainer(structurePieceList)
				);
		}
		catch (Exception e)
		{
			this.logErrorOnce("structure [" + structureStart.getStructure().getClass().getName() + "]", e);
		}
		
		dhRoughStructure.setBlocksFromLevel(dhWorldGenLevel);
		return dhRoughStructure;
	}
	
	/**
	 * In the future we may need to change this in the to handle skipping broken structure pieces
	 * if we hit the same error multiple times. 
	 * But in James' brief testing he didn't see any errors so he doesn't have a baseline
	 * for how important skipping broken pieces would be.
	 */
	private void logErrorOnce(String structureName, Exception e)
	{
		if (LOGGED_STRUCTURE_NAME_SET.add(structureName))
		{
			LOGGER.warn("Failed to generate rough [" + structureName + "], it may be missing from distant LODs until its chunks are generated. This error will only be logged once per structure. Error: [" + e.getMessage() + "].", e);
		}
	}
	
	//endregion
	
	
	
	//=====================//
	// MC version wrappers //
	//=====================//
	//region
	
	private static int getChunkX(ChunkPos chunkPos)
	{
		#if MC_VER <= MC_1_21_11
		return chunkPos.x;
		#else
		return chunkPos.x();
		#endif
	}
	private static int getChunkZ(ChunkPos chunkPos)
	{
		#if MC_VER <= MC_1_21_11
		return chunkPos.z;
		#else
		return chunkPos.z();
		#endif
	}
	
	private static String getStructureRegisteredName(Holder<StructureSet> set)
	{
		#if MC_VER <= MC_1_20_4
		return set.unwrapKey().map((key) -> key.location().toString()).orElse("[unregistered]");
		#else
		return set.getRegisteredName();
		#endif
	}
	
	//endregion
	
	
	
	//================//
	// helper classes //
	//================//
	//region
	
	private record StructureKey(StructureSet set, ChunkPos chunkPos)
	{
		// structure sets contain a lot of data, so comparing them by value would be slow
		@Override
		public boolean equals(Object other)
		{
			return other instanceof StructureKey otherKey
				&& this.set == otherKey.set
				&& this.chunkPos.equals(otherKey.chunkPos);
		}
		@Override
		public int hashCode() { return System.identityHashCode(this.set) * 31 + this.chunkPos.hashCode(); }
	}
	
	//endregion
	
	
	
}
#endif
