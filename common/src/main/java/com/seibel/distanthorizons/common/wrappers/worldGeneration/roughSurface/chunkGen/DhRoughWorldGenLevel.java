package com.seibel.distanthorizons.common.wrappers.worldGeneration.roughSurface.chunkGen;

#if MC_VER <= MC_1_18_2

/** this only works for MC 1.19.2 and newer */
public class DhRoughWorldGenLevel { }

#else

import com.seibel.distanthorizons.common.wrappers.worldGeneration.chunkFileHandling.ChunkFileReader;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.util.objects.posMap.Dh2DPosIntMap;
import com.seibel.distanthorizons.core.util.objects.posMap.Dh2DPosObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

#if MC_VER > MC_1_19_2
import net.minecraft.world.flag.FeatureFlagSet;
#endif

#if MC_VER <= MC_1_20_4
import net.minecraft.world.level.chunk.ChunkStatus;
#else
import net.minecraft.world.level.chunk.status.ChunkStatus;
#endif

#if MC_VER <= MC_1_21_11
import net.minecraft.core.Direction;
import net.minecraft.world.level.ColorResolver;
#endif

#if MC_VER > MC_1_21_10
import net.minecraft.world.attribute.EnvironmentAttributeReader;
import org.jspecify.annotations.NonNull;
#endif

/**
 * A fake level that doesn't have any chunks. <br><br>
 * 
 * The terrain is defined by a height function (solid below the surface, water up to sea level) 
 * and any blocks MC places are stored so they can be put into LODs. <br>
 * This lets us run MC's structure logic without generating the chunks they're in. <br><br>
 * 
 * Not thread safe.
 */
public class DhRoughWorldGenLevel implements WorldGenLevel
{
	private static final int HEIGHT_NOT_FOUND = Integer.MIN_VALUE;
	
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final BlockState WATER = Blocks.WATER.defaultBlockState();
	private static final BlockState DEFAULT_SOLID_BLOCK = Blocks.STONE.defaultBlockState();
	
	
	private final ServerLevel serverLevel;
	private final IHeightGetter heightGetter;
	private final RandomSource random;
	/** for MC 26.4 and newer this is null until {@link DhRoughWorldGenLevel#setTreeSettings} is called */
	@Nullable
	private BiomeManager biomeManager;
	private final int seaLevel;
	private final int minY;
	private final int height;
	
	private final Dh2DPosIntMap yAboveSurfaceByBlockPos = new Dh2DPosIntMap(HEIGHT_NOT_FOUND);
	/** Keys are from {@link BlockPos#asLong()} */
	private final Long2ObjectOpenHashMap<BlockState> placedBlocksByEncodedBlockPos = new Long2ObjectOpenHashMap<>();
	
	/** null if the ground and biomes don't matter */
	@Nullable
	private DhRoughWorldGenLevel.ISurfaceBlockGetter surfaceBlockGetter = null;
	@Nullable
	private IBiomeGetter biomeGetter = null;
	
	private final Dh2DPosObjectMap<BlockState> surfaceBlockByBlockPos = new Dh2DPosObjectMap<>();
	/** the block position directly above the highest placed block, only used for trees */
	private final Dh2DPosIntMap yAbovePlacedBlocksByColumn = new Dh2DPosIntMap(HEIGHT_NOT_FOUND);
	/** same as {@link DhRoughWorldGenLevel#yAbovePlacedBlocksByColumn} but ignores leaves */
	private final Dh2DPosIntMap yAbovePlacedNoLeavesByColumn = new Dh2DPosIntMap(HEIGHT_NOT_FOUND);
	
	/** some structures require a chunk object, even though they don't use its blocks */
	@Nullable
	private ProtoChunk emptyChunk = null;
	private long subTickCount = 0;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	public DhRoughWorldGenLevel(ServerLevel serverLevel, int seaLevel, IHeightGetter heightGetter, RandomSource random)
	{
		this.serverLevel = serverLevel;
		this.seaLevel = seaLevel;
		this.heightGetter = heightGetter;
		this.random = random;
		
		#if MC_VER <= MC_1_21_1
		this.minY = serverLevel.getMinBuildHeight();
		#else
		this.minY = serverLevel.getMinY();
		#endif
		
		this.height = serverLevel.getHeight();
		
		#if MC_VER <= MC_26_3_0
		this.biomeManager = new BiomeManager(serverLevel::getUncachedNoiseBiome, BiomeManager.obfuscateSeed(serverLevel.getSeed()));
		#else
		// MC 26.4's getUncachedBiome() uses block positions instead of quart positions,
		// so it can't be used here, getUncachedBiome() falls back to the server level instead
		this.biomeManager = null;
		#endif
	}
	
	/** 
	 * Trees need to know what they're growing on and,
	 * unlike structures, can't be placed on top of each other.
	 */
	public void setTreeSettings(IBiomeGetter biomeGetter, ISurfaceBlockGetter surfaceBlockGetter)
	{
		this.biomeGetter = biomeGetter;
		this.surfaceBlockGetter = surfaceBlockGetter;
		this.biomeManager = new BiomeManager(biomeGetter::getNoiseBiome, BiomeManager.obfuscateSeed(this.serverLevel.getSeed()));
	}
	
	//endregion constructor
	
	
	
	//================//
	// block wrapping //
	//================//
	//region block wrapping
	
	/**
	 * Moves every placed block outside the block positions: 
	 * (0, 0) through (widthInBlocks - 1, widthInBlocks - 1),
	 * to the opposite side of that square, so the placed features can be repeated without gaps.
	 */
	public void wrapPlacedBlocks(int widthInBlocks)
	{
		// copied so the map can be modified while iterating
		LongArrayList encodedBlockPositions = new LongArrayList(this.placedBlocksByEncodedBlockPos.keySet());
		for (int i = 0; i < encodedBlockPositions.size(); i++)
		{
			long encodedBlockPos = encodedBlockPositions.getLong(i);
			int wrappedX = Math.floorMod(BlockPos.getX(encodedBlockPos), widthInBlocks);
			int wrappedZ = Math.floorMod(BlockPos.getZ(encodedBlockPos), widthInBlocks);
			long encodedWrappedPos = BlockPos.asLong(wrappedX, BlockPos.getY(encodedBlockPos), wrappedZ);
			if (encodedWrappedPos != encodedBlockPos)
			{
				// remove from the far side...
				BlockState blockState = this.placedBlocksByEncodedBlockPos.remove(encodedBlockPos);
				// ...and add to the near side if nothing was placed there
				this.placedBlocksByEncodedBlockPos.putIfAbsent(encodedWrappedPos, blockState);
			}
		}
	}
	
	//endregion block wrapping
	
	
	
	//=========//
	// getters //
	//=========//
	//region getters
	
	/** Calls the consumer for every block MC has placed, including air. */
	public void forEachPlacedBlock(IPlacedBlockConsumer consumer)
	{
		for (Long2ObjectMap.Entry<BlockState> entry : this.placedBlocksByEncodedBlockPos.long2ObjectEntrySet())
		{
			long encodedBlockPos = entry.getLongKey();
			consumer.accept(
				BlockPos.getX(encodedBlockPos), BlockPos.getY(encodedBlockPos), BlockPos.getZ(encodedBlockPos),
				entry.getValue());
		}
	}
	
	/** @return the block position directly above the surface, ignores water and placed blocks */
	public int getYAboveSurface(int blockX, int blockZ)
	{
		int yAboveSurface = this.yAboveSurfaceByBlockPos.get(blockX, blockZ);
		if (yAboveSurface == HEIGHT_NOT_FOUND)
		{
			yAboveSurface = this.heightGetter.getYAboveSurface(blockX, blockZ);
			this.yAboveSurfaceByBlockPos.put(blockX, blockZ, yAboveSurface);
		}
		return yAboveSurface;
	}
	
	/** should only be called after {@link DhRoughWorldGenLevel#setTreeSettings} */
	public Holder<Biome> getSurfaceBiome(int blockX, int blockZ)
	{ 
		if (this.biomeGetter == null)
		{
			LodUtil.assertNotReach("Attempted to get surface biome before setTreeSettings was called.");
		}
		
		return this.biomeGetter.getNoiseBiome(
			blockX >> 2, 
			this.getYAboveSurface(blockX, blockZ) >> 2, 
			blockZ >> 2); 
	}
	
	//endregion getters
	
	
	
	//========//
	// blocks //
	//========//
	//region
	
	@Override
	public BlockState getBlockState(BlockPos pos)
	{
		BlockState placedState = this.placedBlocksByEncodedBlockPos.get(pos.asLong());
		if (placedState != null)
		{
			return placedState;
		}
		
		int blockY = pos.getY();
		if (blockY < this.minY || blockY >= this.minY + this.height)
		{
			return AIR;
		}
		
		int yAboveSurface = this.getYAboveSurface(pos.getX(), pos.getZ());
		if (blockY < yAboveSurface)
		{
			return (blockY == yAboveSurface - 1) 
				? this.getSurfaceBlock(pos.getX(), pos.getZ(), yAboveSurface) 
				: DEFAULT_SOLID_BLOCK;
		}
		else
		{
			return (blockY < this.seaLevel) 
				? WATER 
				: AIR;
		}
	}
	private BlockState getSurfaceBlock(int blockX, int blockZ, int yAboveSurface)
	{
		if (this.surfaceBlockGetter == null)
		{
			return DEFAULT_SOLID_BLOCK;
		}
		
		BlockState block = this.surfaceBlockByBlockPos.get(blockX, blockZ);
		if (block == null)
		{
			block = this.surfaceBlockGetter.getSurfaceBlock(blockX, blockZ, yAboveSurface);
			this.surfaceBlockByBlockPos.put(blockX, blockZ, block);
		}
		return block;
	}
	
	@Override
	public boolean setBlock(BlockPos pos, BlockState blockState, int updateFlags, int updateLimit)
	{
		int blockY = pos.getY();
		if (blockY < this.minY 
			|| blockY >= this.minY + this.height)
		{
			return false;
		}
		
		this.placedBlocksByEncodedBlockPos.put(pos.asLong(), blockState);
		
		if (this.surfaceBlockGetter != null
			&& Heightmap.Types.OCEAN_FLOOR.isOpaque().test(blockState))
		{
			int blockX = pos.getX();
			int blockZ = pos.getZ();
			
			if (blockY >= this.yAbovePlacedBlocksByColumn.get(blockX, blockZ))
			{
				this.yAbovePlacedBlocksByColumn.put(blockX, blockZ, blockY + 1);
			}
			
			if (blockY >= this.yAbovePlacedNoLeavesByColumn.get(blockX, blockZ)
				&& Heightmap.Types.MOTION_BLOCKING_NO_LEAVES.isOpaque().test(blockState))
			{
				this.yAbovePlacedNoLeavesByColumn.put(blockX, blockZ, blockY + 1);
			}
		}
		return true;
	}
	
	@Override
	public boolean removeBlock(BlockPos pos, boolean movedByPiston) 
	{ return this.setBlock(pos, AIR, Block.UPDATE_ALL, 0); }
	@Override
	public boolean destroyBlock(BlockPos pos, boolean dropResources, @Nullable Entity breaker, int updateLimit) 
	{ return this.setBlock(pos, AIR, Block.UPDATE_ALL, updateLimit); }
	
	@Override
	public FluidState getFluidState(BlockPos pos) { return this.getBlockState(pos).getFluidState(); }
	@Override
	public boolean isStateAtPosition(BlockPos pos, Predicate<BlockState> predicate) { return predicate.test(this.getBlockState(pos)); }
	@Override
	public boolean isFluidAtPosition(BlockPos pos, Predicate<FluidState> predicate) { return predicate.test(this.getFluidState(pos)); }
	
	/** LODs don't need block entities, so chest contents and the like can be ignored */
	@Nullable
	@Override
	public BlockEntity getBlockEntity(BlockPos pos) { return null; }
	
	/** 
	 * Placed blocks are ignored for structures since they
	 * should be placed relative to the terrain, not each other. 
	 */
	@Override
	public int getHeight(Heightmap.Types heightmapType, int blockX, int blockZ)
	{
		Dh2DPosIntMap yAbovePlacedByBlockPos;
		if (heightmapType == Heightmap.Types.MOTION_BLOCKING_NO_LEAVES)
		{
			yAbovePlacedByBlockPos = this.yAbovePlacedNoLeavesByColumn;
		}
		else
		{
			yAbovePlacedByBlockPos = this.yAbovePlacedBlocksByColumn;
		}
		
		// always the lowest possible height for structures
		int yAboveHighestBlock = Math.max(
			this.getYAboveSurface(blockX, blockZ),
			yAbovePlacedByBlockPos.get(blockX, blockZ)
		);
		
		boolean ignoreWater = (heightmapType == Heightmap.Types.OCEAN_FLOOR || heightmapType == Heightmap.Types.OCEAN_FLOOR_WG);
		if (ignoreWater)
		{
			return yAboveHighestBlock;
		}
		else
		{
			return Math.max(yAboveHighestBlock, this.seaLevel);
		}
	}
	
	//endregion
	
	
	
	//========//
	// chunks //
	//========//
	//region
	
	@Nullable
	@Override
	public ChunkAccess getChunk(int chunkX, int chunkZ, ChunkStatus targetStatus, boolean loadOrGenerate)
	{
		if (!loadOrGenerate)
		{
			return null;
		}
		
		if (this.emptyChunk == null)
		{
			this.emptyChunk = ChunkFileReader.CreateProtoChunk(this.serverLevel, new ChunkPos(chunkX, chunkZ));
		}
		return this.emptyChunk;
	}
	
	#if MC_VER <= MC_26_3_0
	@Override
	public BiomeManager getBiomeManager() { return this.biomeManager; }
	
	@Override
	public Holder<Biome> getUncachedNoiseBiome(int quartX, int quartY, int quartZ) { return this.serverLevel.getUncachedNoiseBiome(quartX, quartY, quartZ); }
	#else
	/**
	 * MC 26.4 removed getBiomeManager(), so biome lookups (IE feature biome checks)
	 * end up here since {@link DhRoughWorldGenLevel#getChunk} doesn't return a chunk.
	 */
	@Override
	public @NonNull Holder<Biome> getUncachedBiome(int blockX, int blockY, int blockZ)
	{
		if (this.biomeManager != null)
		{
			return this.biomeManager.getBiome(blockX, blockY, blockZ);
		}
		else
		{
			return this.serverLevel.getUncachedBiome(blockX, blockY, blockZ);
		}
	}
	#endif
	
	//endregion
	
	
	
	//==================//
	// level properties //
	//==================//
	//region
	
	@Override
	public ServerLevel getLevel() { return this.serverLevel; }
	@Nullable
	@Override
	public MinecraftServer getServer() { return this.serverLevel.getServer(); }
	@Override
	public ChunkSource getChunkSource() { return this.serverLevel.getChunkSource(); }
	@Override
	public RegistryAccess registryAccess() { return this.serverLevel.registryAccess(); }
	
	#if MC_VER > MC_1_19_2
	@Override
	public FeatureFlagSet enabledFeatures() { return this.serverLevel.enabledFeatures(); }
	#endif
	
	@Override
	public LevelData getLevelData() { return this.serverLevel.getLevelData(); }
	@Override
	public DimensionType dimensionType() { return this.serverLevel.dimensionType(); }
	
	#if MC_VER <= MC_1_21_10
	@Override
	public long dayTime() { return this.serverLevel.dayTime(); }
	#else
	@Override
	public EnvironmentAttributeReader environmentAttributes() { return EnvironmentAttributeReader.EMPTY; }
	#endif
	
	@Override
	public WorldBorder getWorldBorder() { return this.serverLevel.getWorldBorder(); }
	@Override
	public LevelLightEngine getLightEngine() { return this.serverLevel.getLightEngine(); }
	
	/** 
	 * MC generates features before lighting, so everything is dark. <br>
	 * These also prevent us from accessing the server's lighting on the wrong thread. 
	 */
	@Override
	public int getBrightness(LightLayer layer, BlockPos pos) { return 0; }
	/** @see #getBrightness(LightLayer, BlockPos)  */
	@Override
	public int getRawBrightness(BlockPos pos, int darkening) { return 0; }
	
	#if MC_VER <= MC_1_21_11
	/** only used for rendering */
	@Override
	public float getShade(Direction direction, boolean shade) { return 1.0f; }
	@Override
	public int getBlockTint(BlockPos pos, ColorResolver colorResolver) { return colorResolver.getColor(this.biomeManager.getBiome(pos).value(), pos.getX(), pos.getZ()); }
	#endif
	
	@Override
	public DifficultyInstance getCurrentDifficultyAt(BlockPos pos) 
	{ return new DifficultyInstance(this.serverLevel.getDifficulty(), 0L, 0L, 0.0f); }
	
	@Override
	public long getSeed() { return this.serverLevel.getSeed(); }
	@Override
	public RandomSource getRandom() { return this.random; }
	@Override
	public int getSeaLevel() { return this.seaLevel; }
	
	#if MC_VER <= MC_1_21_1
	@Override
	public int getMinBuildHeight() { return this.minY; }
	/** MC renamed getMinBuildHeight() to getMinY() in 1.21.3, this keeps our code consistent */
	public int getMinY() { return this.minY; }
	#else
	@Override
	public int getMinY() { return this.minY; }
	#endif
	
	@Override
	public int getHeight() { return this.height; }
	@Override
	public int getSkyDarken() { return 0; }
	@Override
	public boolean isClientSide() { return false; }
	
	//endregion
	
	
	
	//================//
	// ignored events //
	//================//
	//region
	
	@Override
	public LevelTickAccess<Block> getBlockTicks() { return BlackholeTickAccess.emptyLevelList(); }
	@Override
	public LevelTickAccess<Fluid> getFluidTicks() { return BlackholeTickAccess.emptyLevelList(); }
	@Override
	public long nextSubTickCount() { return this.subTickCount++; }
	
	@Override
	public boolean addFreshEntity(Entity entity) { return false; }
	@Override
	public void addFreshEntityWithPassengers(Entity entity) { }
	@Override
	public <T extends Entity> List<T> getEntities(EntityTypeTest<Entity, T> type, AABB boundingBox, Predicate<? super T> selector) { return Collections.emptyList(); }
	@Override
	public List<Entity> getEntities(@Nullable Entity except, AABB boundingBox, @Nullable Predicate<? super Entity> selector) { return Collections.emptyList(); }
	@Override
	public List<? extends Player> players() { return Collections.emptyList(); }
	
	#if MC_VER <= MC_1_21_4
	@Override
	public void playSound(@Nullable Player except, BlockPos pos, SoundEvent sound, SoundSource source, float volume, float pitch) { }
	@Override
	public void levelEvent(@Nullable Player source, int type, BlockPos pos, int data) { }
	#else
	@Override
	public void playSound(@Nullable Entity except, BlockPos pos, SoundEvent sound, SoundSource source, float volume, float pitch) { }
	@Override
	public void levelEvent(@Nullable Entity source, int type, BlockPos pos, int data) { }
	#endif
	
	@Override
	public void addParticle(ParticleOptions particle, double x, double y, double z, double velX, double velY, double velZ) { }
	
	#if MC_VER <= MC_1_20_4
	@Override
	public void gameEvent(GameEvent gameEvent, Vec3 position, GameEvent.Context context) { }
	#else
	@Override
	public void gameEvent(Holder<GameEvent> gameEvent, Vec3 position, GameEvent.Context context) { }
	#endif
	
	//endregion
	
	
	
	//================//
	// helper classes //
	//================//
	//region
	
	@FunctionalInterface
	public interface IHeightGetter
	{
		/** @return the block position directly above the solid surface */
		int getYAboveSurface(int blockX, int blockZ);
	}
	
	@FunctionalInterface
	public interface ISurfaceBlockGetter
	{
		/** 
		 * @param yAboveSurface the block position directly above the surface 
		 * @return the block at the top of the terrain
		 */
		BlockState getSurfaceBlock(int blockX, int blockZ, int yAboveSurface);
	}
	
	@FunctionalInterface
	public interface IBiomeGetter
	{
		/** 
		 * positions are in quarts, IE: <br>
		 * <code>
		 * block position / 4
		 * </code>
		 */
		Holder<Biome> getNoiseBiome(int quartX, int quartY, int quartZ);
	}
	
	@FunctionalInterface
	public interface IPlacedBlockConsumer
	{
		void accept(int blockX, int blockY, int blockZ, BlockState blockState);
	}
	
	//endregion
	
	
	
}
#endif
