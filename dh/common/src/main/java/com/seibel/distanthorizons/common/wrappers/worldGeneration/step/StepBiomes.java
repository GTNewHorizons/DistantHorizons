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

package com.seibel.distanthorizons.common.wrappers.worldGeneration.step;

#if MC_VER > MC_1_12_2
import java.util.ArrayList;

import com.seibel.distanthorizons.common.wrappers.chunk.ChunkWrapper;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.DhChunkGenerator;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.params.ThreadWorldGenParams;

import com.seibel.distanthorizons.common.wrappers.worldGeneration.mimicObject.DhLitWorldGenRegion;
import com.seibel.distanthorizons.core.util.gridList.ArrayGridList;
import net.minecraft.world.level.chunk.ChunkAccess;

#if MC_VER >= MC_1_18_2
import net.minecraft.world.level.levelgen.blending.Blender;
#endif

#if MC_VER <= MC_1_20_4
import net.minecraft.world.level.chunk.ChunkStatus;
#else
import net.minecraft.world.level.chunk.status.ChunkStatus;
#endif

#if MC_VER <= MC_26_3_0
#else
import java.util.HashMap;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.NoiseBiomeChunk;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
#endif

public final class StepBiomes extends AbstractWorldGenStep
{
	private final DhChunkGenerator dhChunkGen;
	
	public static final ChunkStatus STATUS = ChunkStatus.BIOMES;
	
	
	
	//=============//
	// constructor //
	//=============//
	
	public StepBiomes(DhChunkGenerator dhChunkGen) { this.dhChunkGen = dhChunkGen; }
	
	
	
	//==================//
	// abstract methods //
	//==================//
	
	@Override
	public ChunkStatus getChunkStatus() { return STATUS; }
	
	@Override
	public void generateGroup(
		ThreadWorldGenParams tParams, DhLitWorldGenRegion worldGenRegion,
		ArrayGridList<ChunkWrapper> chunkWrappers)
	{
		ArrayList<ChunkWrapper> chunksToGen = this.getChunkWrappersToGenerate(chunkWrappers);

		#if MC_VER > MC_26_3_0
		// must be done for every chunk before any are upscaled, since upscaling reads neighboring noise biomes
		this.generateNoiseBiomes(worldGenRegion, chunksToGen);
		NoiseBiomeResolver groupNoiseBiomeResolver = this.createNoiseBiomeResolver(chunkWrappers);
		#endif

		for (ChunkWrapper chunkWrapper : chunksToGen)
		{
			ChunkAccess chunk = chunkWrapper.getChunk();
			
			
			#if MC_VER < MC_1_18_2
			this.dhChunkGen.globalParams.generator.createBiomes(this.dhChunkGen.globalParams.biomes, chunk);
			#elif MC_VER < MC_1_19_2
			chunk = this.dhChunkGen.confirmFutureWasRunSynchronously(
						this.dhChunkGen.globalParams.generator.createBiomes(
							this.dhChunkGen.globalParams.biomes, 
							Runnable::run, 
							Blender.of(worldGenRegion),
							tParams.structFeatManager.forWorldGenRegion(worldGenRegion), 
							chunk)
					);
			#elif MC_VER < MC_1_19_4
			chunk = this.dhChunkGen.confirmFutureWasRunSynchronously(
						this.dhChunkGen.globalParams.generator.createBiomes(
							this.dhChunkGen.globalParams.biomes, 
							Runnable::run, 
							this.dhChunkGen.globalParams.randomState, Blender.of(worldGenRegion),
							tParams.structFeatManager.forWorldGenRegion(worldGenRegion), 
							chunk)
					);
			#elif MC_VER < MC_1_21_1
			chunk = this.dhChunkGen.confirmFutureWasRunSynchronously(
						this.dhChunkGen.globalParams.generator.createBiomes(
							Runnable::run,
							this.dhChunkGen.globalParams.randomState,
							Blender.of(worldGenRegion),
							tParams.structFeatManager.forWorldGenRegion(worldGenRegion),
							chunk)
					);
			#elif MC_VER <= MC_26_3_0
			chunk = this.dhChunkGen.confirmFutureWasRunSynchronously(
						this.dhChunkGen.globalParams.generator.createBiomes(
							this.dhChunkGen.globalParams.randomState, 
							Blender.of(worldGenRegion),
							tParams.structFeatManager.forWorldGenRegion(worldGenRegion),
							chunk)
					);
			#else
			chunk = this.dhChunkGen.confirmFutureWasRunSynchronously(
						this.dhChunkGen.globalParams.generator.createBiomes(
							groupNoiseBiomeResolver,
							this.dhChunkGen.globalParams.randomState,
							chunk)
					);
			#endif
		}
	}
	
	
	
	//=========//
	// MC 26.4 //
	//=========//
	//region
	
	#if MC_VER <= MC_26_3_0
	#else
	
	/**
	 * MC 26.4 split biome generation into two steps: <br>
	 * 1. {@link ChunkStatus#NOISE_BIOMES}: each chunk samples its coarse (quart resolution) biomes into a {@link NoiseBiomeChunk} <br>
	 * 2. {@link ChunkStatus#BIOMES}: the final biomes are upscaled using the noise biomes of the chunk <i>and its neighbors</i> <br><br>
	 *
	 * DH runs both here so its step list doesn't need to change.
	 * Every chunk being generated has its noise biomes created first since
	 * neighbors need them for upscaling.
	 */
	private void generateNoiseBiomes(DhLitWorldGenRegion worldGenRegion, ArrayList<ChunkWrapper> chunksToGen)
	{
		Blender blender = Blender.of(worldGenRegion);
		PalettedContainerFactory containerFactory = this.dhChunkGen.globalParams.mcServerLevel.palettedContainerFactory();
		
		for (ChunkWrapper chunkWrapper : chunksToGen)
		{
			ChunkAccess chunk = chunkWrapper.getChunk();
			if (chunk instanceof ProtoChunk
				&& ((ProtoChunk) chunk).getNoiseBiomeChunk() == null)
			{
				this.dhChunkGen.confirmFutureWasRunSynchronously(
					this.dhChunkGen.globalParams.generator.createNoiseBiomes(
						this.dhChunkGen.globalParams.randomState,
						blender,
						(ProtoChunk) chunk,
						containerFactory)
				);
			}
		}
	}

	/**
	 * Mirrors vanilla's <code>ChunkStatusTasks.makeNoiseBiomeResolver</code>,
	 * but pulls neighbors from DH's chunk group instead of vanilla's chunk holders. <br>
	 * Neighbors outside the group fall back to sampling the biome source directly.
	 */
	private NoiseBiomeResolver createNoiseBiomeResolver(ArrayGridList<ChunkWrapper> chunkWrappers)
	{
		HashMap<Long, NoiseBiomeResolver> resolverByChunkPos = new HashMap<>(chunkWrappers.size());
		for (ChunkWrapper chunkWrapper : chunkWrappers)
		{
			if (chunkWrapper == null)
			{
				continue;
			}

			ChunkAccess chunk = chunkWrapper.getChunk();
			NoiseBiomeResolver resolver = null;
			if (chunk instanceof ProtoChunk)
			{
				resolver = ((ProtoChunk) chunk).getNoiseBiomeChunk();
			}

			if (resolver == null)
			{
				// chunk has already been upscaled, use its final biomes (same as vanilla)
				resolver = (quartX, quartY, quartZ) -> chunk.getBiome(QuartPos.toBlock(quartX), QuartPos.toBlock(quartY), QuartPos.toBlock(quartZ));
			}

			ChunkPos pos = chunk.getPos();
			resolverByChunkPos.put(ChunkPos.pack(pos.x(), pos.z()), resolver);
		}

		NoiseBiomeResolver fallbackResolver = this.dhChunkGen.globalParams.generator.getBiomeSource().createUncachedResolver(this.dhChunkGen.globalParams.randomState);
		return (quartX, quartY, quartZ) ->
		{
			NoiseBiomeResolver resolver = resolverByChunkPos.get(ChunkPos.pack(QuartPos.toSection(quartX), QuartPos.toSection(quartZ)));
			return (resolver != null ? resolver : fallbackResolver).getNoiseBiome(quartX, quartY, quartZ);
		};
	}
	#endif
	
	//endregion
	
	
	
}
#endif