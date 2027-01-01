package com.seibel.distanthorizons.core.generation.queues;

import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.file.fullDatafile.V2.FullDataSourceProviderV2;
import com.seibel.distanthorizons.core.generation.tasks.DataSourceRetrievalResult;
import com.seibel.distanthorizons.core.generation.tasks.ERetrievalResultState;
import com.seibel.distanthorizons.core.generation.tasks.ERetrievalType;
import com.seibel.distanthorizons.core.level.DhClientLevel;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.multiplayer.client.AbstractFullDataNetworkRequestQueue;
import com.seibel.distanthorizons.core.multiplayer.client.ClientNetworkState;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.render.renderer.IDebugRenderable;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.util.WorldGenUtil;
import com.seibel.distanthorizons.core.util.objects.RollingAverage;
import com.seibel.distanthorizons.core.logging.DhLogger;

import java.util.concurrent.*;

public class RemoteWorldRetrievalQueue extends AbstractFullDataNetworkRequestQueue implements IFullDataSourceRetrievalQueue, IDebugRenderable
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();
	
	private volatile long estimatedRemainingChunkCount = 0;
	private volatile long estimatedRemainingLodCount = 0;
	
	private boolean canRegenerate = false;
	
	private final RollingAverage rollingAverageChunkGenTimeInMs = new RollingAverage(1_000);
	@Override public RollingAverage getRollingAverageChunkGenTimeInMs() { return this.rollingAverageChunkGenTimeInMs; }
	
	private final RollingAverage rollingAverageLodGenTimeInMs = new RollingAverage(1_000);
	@Override public RollingAverage getRollingAverageLodGenTimeInMs() { return this.rollingAverageLodGenTimeInMs; }
	
	
	
	//=============//
	// constructor //
	//=============//
	
	public RemoteWorldRetrievalQueue(ClientNetworkState networkState, DhClientLevel level)
	{ super(networkState, level, false, Config.Client.Advanced.Debugging.DebugWireframe.showWorldGenQueue); }
	
	
	
	//===========================//
	// retrieval queue overrides //
	//===========================//
	
	@Override
	public void startAndSetTargetPos(DhBlockPos2D targetPos) { super.tick(targetPos); }
	
	@Override
	public byte lowestDataDetail() { return FullDataSourceProviderV2.ROOT_SECTION_DETAIL_LEVEL; }
	@Override
	public byte highestDataDetail() { return LodUtil.BLOCK_DETAIL_LEVEL; }
	
	@Override 
	public String getRetrievalTypeName() { return "downloading"; }
	
	@Override
	public ERetrievalType getRetrievalTypeForPos(long pos)
	{
		if (!this.networkState.sessionConfig.getGeneratorPlan().surfaceGenEnabled)
		{
			return ERetrievalType.CHUNK_SIZED;
		}
		
		return IFullDataSourceRetrievalQueue.super.getRetrievalTypeForPos(pos);
	}
	
	@Override
	public CompletableFuture<DataSourceRetrievalResult> submitRetrievalTask(long sectionPos, byte requiredDataDetail)
	{
		long generationStartMsTime = System.currentTimeMillis();
		
		
		CompletableFuture<DataSourceRetrievalResult> future = super.submitRequest(sectionPos, /* client timestamp */null);
		future.thenAccept((DataSourceRetrievalResult result) -> 
		{
			// only add the time on successes
			// it won't be a perfect estimate but fails will often come back faster, skewing the time faster
			if (result.state == ERetrievalResultState.SUCCESS)
			{
				long totalGenTimeInMs = System.currentTimeMillis() - generationStartMsTime;
				
				if (this.getRetrievalTypeForPos(sectionPos) == ERetrievalType.CHUNK_SIZED)
				{
					int chunkWidth = DhSectionPos.getChunkWidth(sectionPos);
					int chunkCount = chunkWidth * chunkWidth;
					double timePerChunk = (double) totalGenTimeInMs / (double) chunkCount;
					this.rollingAverageChunkGenTimeInMs.add(timePerChunk);
				}
				else
				{
					this.rollingAverageLodGenTimeInMs.add(totalGenTimeInMs);
				}
			}
		});
		return future;
	}
	
	@Override
	public boolean getCanRegenerate() { return this.canRegenerate; }
	@Override
	public void setCanRegenerate(boolean canRegen)
	{ this.canRegenerate = canRegen; }
	
	@Override
	public CompletableFuture<Void> startClosingAsync(boolean cancelCurrentGeneration, boolean alsoInterruptRunning)
	{ return super.startClosingAsync(alsoInterruptRunning); }
	
	
	
	//=================================//
	// network request queue overrides //
	//=================================//
	
	@Override
	protected int getRequestRateLimit() { return this.networkState.sessionConfig.getGenerationRequestRateLimit(); }

	public boolean isRetrievalAllowed(long sectionPos)
	{
		return this.sectionInAllowedGenerationRadius(sectionPos, this.level.getTargetPosForGeneration());
	}

	@Override
	protected boolean sectionInAllowedGenerationRadius(long sectionPos, DhBlockPos2D targetPos)
	{
		if (this.networkState.sessionConfig.getGenerationMaxChunkRadius() > 0)
		{
			boolean posInRange = WorldGenUtil.isPosInWorldGenRange(
				sectionPos,
				this.networkState.sessionConfig.getGenerationCenterChunkX(), this.networkState.sessionConfig.getGenerationCenterChunkZ(),
				this.networkState.sessionConfig.getGenerationMaxChunkRadius()
				);
			if (!posInRange)
			{
				return false;
			}
		}
		
		return DhSectionPos.getChebyshevSignedBlockDistance(sectionPos, targetPos) <= this.networkState.sessionConfig.getMaxGenerationRequestDistance() * 16;
	}
	@Override
	protected String getQueueName() { return "World Remote Generation Queue"; }
	
	
	
	//===============//
	// debug display //
	//===============//
	
	@Override
	public long getRetrievalEstimatedRemainingChunkCount() { return this.estimatedRemainingChunkCount; }
	@Override
	public void setRetrievalEstimatedRemainingChunkCount(long newEstimate) { this.estimatedRemainingChunkCount = newEstimate; }
	
	@Override
	public long getRetrievalEstimatedRemainingLodCount() { return this.estimatedRemainingLodCount; }
	@Override
	public void setRetrievalEstimatedRemainingLodCount(long newEstimate) { this.estimatedRemainingLodCount = newEstimate; }
	
	@Override 
	public long getQueuedChunkCount() { return this.getQueuedCount(ERetrievalType.CHUNK_SIZED); }
	@Override 
	public long getQueuedLodCount() { return this.getQueuedCount(ERetrievalType.N_SIZED); }
	private long getQueuedCount(ERetrievalType retrievalType)
	{
		long count = 0;
		
		// in-progress tasks stay in this map until they finish
		for (long pos : this.waitingTasksBySectionPos.keySet())
		{
			if (this.getRetrievalTypeForPos(pos) == retrievalType)
			{
				count += this.getRetrievalCountForPos(pos);
			}
		}
		
		return count;
	}
	
	
}