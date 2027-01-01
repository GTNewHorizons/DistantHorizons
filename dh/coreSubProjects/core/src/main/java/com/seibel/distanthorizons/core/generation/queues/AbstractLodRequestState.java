package com.seibel.distanthorizons.core.generation.queues;

import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorProgressDisplayLocation;
import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.generation.tasks.ERetrievalType;
import com.seibel.distanthorizons.core.level.DhServerLevel;
import com.seibel.distanthorizons.core.level.IDhLevel;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.logging.f3.F3Screen;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.util.FormatUtil;
import com.seibel.distanthorizons.core.util.ThreadUtil;
import com.seibel.distanthorizons.core.util.objects.RollingAverage;
import com.seibel.distanthorizons.core.util.threading.PriorityTaskPicker;
import com.seibel.distanthorizons.core.util.threading.ThreadPoolUtil;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;

/** 
 * Handles the {@link IFullDataSourceRetrievalQueue} and any other necessary world gen information. 
 * 
 * @see LodRequestModule
 * @see IFullDataSourceRetrievalQueue
 */
public abstract class AbstractLodRequestState
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();
	
	/** static so we only send the disable message once per session */
	private static long firstProgressMessageSentMs = 0;
	
	
	
	public final IDhLevel dhLevel;
	public final IFullDataSourceRetrievalQueue retrievalQueue;
	
	private final ThreadPoolExecutor progressUpdaterThread = ThreadUtil.makeSingleDaemonThreadPool("World Gen Progress Updater");
	private volatile boolean progressUpdateThreadRunning = false;
	private volatile boolean closed = false;
	
	
	
	//===========================//
	// request queue and logging //
	//===========================//
	//region
	
	public AbstractLodRequestState(IDhLevel dhLevel, IFullDataSourceRetrievalQueue retrievalQueue)
	{
		this.dhLevel = dhLevel;
		this.retrievalQueue = retrievalQueue;
	}
	
	//endregion
	
	
	
	//===========================//
	// request queue and logging //
	//===========================//
	//region
	
	/** @param targetPosForRequest the position that world generation should be centered around */
	public void startRequestQueueAndSetTargetPos(DhBlockPos2D targetPosForRequest)
	{
		this.retrievalQueue.startAndSetTargetPos(targetPosForRequest);
		this.startProgressUpdateThread();
	}
	private void startProgressUpdateThread()
	{
		// only start the thread once
		if (!this.progressUpdateThreadRunning 
			// closed check if to make sure a race condition doesn't happen where 
			// the thread is re-created during shutdown
			&& !this.closed)
		{
			this.progressUpdateThreadRunning = true;
			
			this.progressUpdaterThread.execute(() ->
			{
				while (this.progressUpdateThreadRunning)
				{
					try
					{
						this.sendRetrievalProgress();
						
						// sleep so we only see an update once in a while
						int sleepTimeInSec = Config.Common.WorldGenerator.generationProgressDisplayIntervalInSeconds.get();
						Thread.sleep(sleepTimeInSec * 1_000L);
					}
					catch (InterruptedException e)
					{
						// the executor was shut down
						return;
					}
					catch (Exception e)
					{
						LOGGER.error("Unexpected issue displaying chunk retrieval progress [" + e.getMessage() + "].", e);
					}
				}
			});
		}
	}
	private void sendRetrievalProgress()
	{
		// format the remaining chunks or LODs
		ProgressEstimate progress = this.getProgressEstimate();
		
		
		String message = "DH is "+this.retrievalQueue.getRetrievalTypeName()+" "+progress.retrievalTypeName+". ";
		if (this.dhLevel.getClass() == DhServerLevel.class)
		{
			// server levels can have multiple world generators running at once,
			// this helps us track of which queue is which
			message += "For " + this.dhLevel.getLevelWrapper().getDimensionName() + " ";
		}
		message += progress.remainingCountStr + " left.";
		
		// show a message about how to disable progress logging if requested
		int msToShowDisableInstructions = Config.Common.WorldGenerator.generationProgressDisableMessageDisplayTimeInSeconds.get() * 1_000;
		if (msToShowDisableInstructions > 0)
		{
			long timeSinceFirstMessageInMs = (System.currentTimeMillis() - firstProgressMessageSentMs);
			// always show this message for the first tick
			if (firstProgressMessageSentMs == 0
				// show this message if there is still time
				|| timeSinceFirstMessageInMs < msToShowDisableInstructions)
			{
				// append to the current message
				message += " This message can be hidden in the DH config.";
			}
		}
		
		// add the remaining time estimate if available
		//double genCountPerSec = this.getGenEstimatedCountPerSecond(retrievalType);
		if (progress.countPerSec > 0)
		{
			long estimatedRemainingTime = (long) (progress.remainingCount / progress.countPerSec);
			message += " ETA: " + FormatUtil.formatSecEta(estimatedRemainingTime);
			
			if (Config.Common.WorldGenerator.generationProgressIncludeChunksPerSecond.get())
			{
				message += " at " + F3Screen.NUMBER_FORMAT.format(progress.countPerSec) + " per sec";
			}
		}
		
		// only log if there is something needing to be generated
		if (progress.remainingCount != 0)
		{
			// determine where to log
			EDhApiDistantGeneratorProgressDisplayLocation displayLocation = Config.Common.WorldGenerator.showGenerationProgress.get();
			if (displayLocation == EDhApiDistantGeneratorProgressDisplayLocation.OVERLAY)
			{
				ClientApi.INSTANCE.queueOverlayMessage(message);
			}
			else if (displayLocation == EDhApiDistantGeneratorProgressDisplayLocation.CHAT)
			{
				// fast chat queue since the messages can be sent very quickly
				ClientApi.INSTANCE.queueFastChatMessage(message);
			}
			else if (displayLocation == EDhApiDistantGeneratorProgressDisplayLocation.LOG)
			{
				LOGGER.info(message);
			}
			
			
			// mark when the first message was sent
			if (firstProgressMessageSentMs == 0)
			{
				firstProgressMessageSentMs = System.currentTimeMillis();
			}
		}
	}
	
	//endregion
	
	
	
	//=====================//
	// progress estimating //
	//=====================//
	//region progress estimating
	
	public ProgressEstimate getProgressEstimate()
	{
		long lodGenEstimate = this.getGenEstimatedRemainingCount(ERetrievalType.N_SIZED);
		
		
		ERetrievalType retrievalType = ERetrievalType.N_SIZED;
		long remainingCount = lodGenEstimate;
		String retrievalTypeName = "LODs";
		// N-sized LODs are generated first, so show those
		// tasks first over chunk-sized requests
		if (lodGenEstimate <= 0)
		{
			retrievalType = ERetrievalType.CHUNK_SIZED;
			remainingCount = this.getGenEstimatedRemainingCount(ERetrievalType.CHUNK_SIZED);
			retrievalTypeName = "chunks";
		}
		
		double genCountPerSec = this.getGenEstimatedCountPerSecond(retrievalType);
		String remainingCountStr = F3Screen.NUMBER_FORMAT.format(remainingCount);
		
		return new ProgressEstimate(
			retrievalType, retrievalTypeName, 
			remainingCount, remainingCountStr, 
			genCountPerSec
		);
	}
	
	/** @return the number of chunks or LODs that are queued, in progress, or waiting to be queued */
	private long getGenEstimatedRemainingCount(ERetrievalType retrievalType)
	{
		if (retrievalType == ERetrievalType.CHUNK_SIZED)
		{
			return this.retrievalQueue.getRetrievalEstimatedRemainingChunkCount() + this.retrievalQueue.getQueuedChunkCount();
		}
		else
		{
			return this.retrievalQueue.getRetrievalEstimatedRemainingLodCount() + this.retrievalQueue.getQueuedLodCount();
		}
	}
	
	/** @return the number of chunks or LODs retrieved per second, -1 if this method isn't supported or available */
	private double getGenEstimatedCountPerSecond(ERetrievalType retrievalType)
	{
		RollingAverage avg = (retrievalType == ERetrievalType.CHUNK_SIZED)
			? this.retrievalQueue.getRollingAverageChunkGenTimeInMs()
			: this.retrievalQueue.getRollingAverageLodGenTimeInMs();
		if (avg == null)
		{
			return -1;
		}
		
		double averageTimeInMs = avg.getAverage();
		if (!(averageTimeInMs > 0))
		{
			// NaN if nothing has been retrieved yet,
			// zero if everything finished in under a millisecond
			return -1;
		}
		
		
		PriorityTaskPicker.Executor executor = ThreadPoolUtil.getWorldGenExecutor();
		int threadCount = 1;
		if (executor != null)
		{
			threadCount = executor.getPoolSize();
		}
		
		// convert generation time in milliseconds to chunks/LODs per second
		double genCountPerSecond = (1 / averageTimeInMs) * 1_000;
		// estimate the number of chunks/LODs that can be processed per second by all threads
		// Note: this is probably higher than the actual number, we might want to drop this by 1 or 2 to give a more realistic estimate
		genCountPerSecond = threadCount * genCountPerSecond;
		
		return genCountPerSecond;
	}
	
	//endregion progress estimating
	
	
	
	//================//
	// base overrides //
	//================//
	//region
	
	public CompletableFuture<Void> closeAsync(boolean doInterrupt)
	{
		this.closed = true;
		this.progressUpdateThreadRunning = false;
		this.progressUpdaterThread.shutdownNow();
		
		return this.retrievalQueue.startClosingAsync(true, doInterrupt)
			.exceptionally(e ->
				{
					LOGGER.error("Error during first stage of generation queue shutdown, Error: [" + e.getMessage() + "].", e);
					return null;
				}
			).thenRun(this.retrievalQueue::close)
			.exceptionally(e ->
			{
				LOGGER.error("Error during second stage of generation queue shutdown, Error: [" + e.getMessage() + "].", e);
				return null;
			});
	}
	
	//endregion
	
	
	
	//================//
	// helper classes //
	//================//
	//region helper classes
	
	public static class ProgressEstimate
	{
		public ERetrievalType retrievalType;
		public String retrievalTypeName;
		
		public long remainingCount;
		public String remainingCountStr;
		
		public double countPerSec;
		
		
		public ProgressEstimate(
			ERetrievalType retrievalType, String retrievalTypeName, 
			long remainingCount, String remainingCountStr,
			double countPerSec)
		{
			this.retrievalType = retrievalType;
			this.retrievalTypeName = retrievalTypeName;
			
			this.remainingCount = remainingCount;
			this.remainingCountStr = remainingCountStr;
			
			this.countPerSec = countPerSec;
		}
	}
	
	//endregion helper classes
	
	
	
}
