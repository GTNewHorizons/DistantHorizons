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

package com.seibel.distanthorizons.core.generation.queues;

import com.seibel.distanthorizons.core.generation.tasks.DataSourceRetrievalResult;
import com.seibel.distanthorizons.core.generation.tasks.ERetrievalType;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.render.QuadTree.LodQuadTree;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.util.objects.RollingAverage;
import com.seibel.distanthorizons.coreapi.util.BitShiftUtil;

import java.io.Closeable;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Used to track what some of the full data sources the system currently
 * wants but doesn't have. <br>
 * IE, what sections should be generated via the world generator. <br><br>
 * 
 * Note: <br>
 * This won't contain every position that needs to be retrieved 
 * since that would cause issues when moving or with extreme
 * render distances. <br><br>
 * 
 * Used by both world gen and server networking.
 * 
 * @see LodQuadTree
 * @see AbstractLodRequestState
 * @see LodRequestModule
 */
public interface IFullDataSourceRetrievalQueue extends Closeable
{
	//=========//
	// getters //
	//=========//
	//region
	
	/** 
	 * The largest numerical detail level. <br>
	 * Detail level is absolute, not section;
	 * IE 0 = Block, 1 = 2x2 blocks, etc.
	 */
	byte lowestDataDetail();
	/** 
	 * The smallest numerical detail level. <br>
	 * Detail level is absolute, not section;
	 * IE 0 = Block, 1 = 2x2 blocks, etc.
	 */
	byte highestDataDetail();
	
	/** 
	 * Returns a value like "downloading" or "generating" depending on how the LODs are being retrieved.
	 * Used to make the progress message easier to understand.
	 */
	String getRetrievalTypeName();
	
	/** 
	 * Returns how many chunks or LODs need to be retrieved to fill the given position. 
	 * @see IFullDataSourceRetrievalQueue#getRetrievalTypeForPos(long) 
	 */
	default long getRetrievalCountForPos(long pos)
	{
		if (this.getRetrievalTypeForPos(pos) == ERetrievalType.CHUNK_SIZED)
		{
			long chunkWidth = DhSectionPos.getChunkWidth(pos);
			return chunkWidth * chunkWidth;
		}
		
		// positions larger than the queue supports will be split into 
		// their 4 children until they're small enough to be generated
		int lowestSectionDetail = DhSectionPos.SECTION_MINIMUM_DETAIL_LEVEL + this.lowestDataDetail();
		int splitCount = Math.max(0, DhSectionPos.getDetailLevel(pos) - lowestSectionDetail);
		return BitShiftUtil.powerOfTwo(splitCount * 2L);
	}
	/**
	 * Returns how the given position will be retrieved. <br>
	 * Large positions are still {@link ERetrievalType#CHUNK_SIZED} if this queue can only
	 * handle chunks, since they'll be split up before being retrieved.
	 */
	default ERetrievalType getRetrievalTypeForPos(long pos)
	{
		boolean chunkSized = (DhSectionPos.getDetailLevel(pos) <= DhSectionPos.SECTION_BLOCK_DETAIL_LEVEL);
		boolean onlyChunksSupported = (this.lowestDataDetail() <= LodUtil.BLOCK_DETAIL_LEVEL);
		
		if (chunkSized || onlyChunksSupported)
		{
			return ERetrievalType.CHUNK_SIZED;
		}
		else
		{
			return ERetrievalType.N_SIZED;
		}
	}
	
	//endregion
	
	
	
	//=======//
	// setup //
	//=======//
	//region
	
	/** 
	 * Starts the retrieval process if not already running,
	 * and if running updates the target position.
	 * 
	 * @param targetPos the position that retrieval should be centered around, 
	 *                  generally this will be the player's position. 
	 * */
	void startAndSetTargetPos(DhBlockPos2D targetPos);
	
	//endregion
	
	
	
	//===============//
	// task handling //
	//===============//
	//region
	
	/**
	 * Used to make sure the low-quality LODs
	 * are generated first (if requested).
	 */
	boolean getCanRegenerate();
	void setCanRegenerate(boolean retrievingLowDetailLods);
	
	/** 
	 * Generally the retrieval queue should be fairly small, so its faster to iterate over the existing list
	 * and check if each one is valid vs dumbly attempting to remove every position that just went out of range.
	 */
	void removeRetrievalRequestIf(DhSectionPos.IPrimitiveLongConsumer removeIf);
	
	/**
	 * Can be used to check if any queued tasks
	 * meet a certain positional state
	 */
	boolean requestPosExistsWhere(DhSectionPos.IPrimitiveLongConsumer returnTrueIf);
	
	CompletableFuture<DataSourceRetrievalResult> submitRetrievalTask(long pos, byte requiredDataDetail);
	
	//endregion
	
	
	
	//==========//
	// shutdown //
	//==========//
	//region
	
	/** Can be used to let any lingering generation requests finish before fully shutting down the system */
	CompletableFuture<Void> startClosingAsync(boolean cancelCurrentGeneration, boolean alsoInterruptRunning);
	
	@Override
	void close();
	
	//endregion
	
	
	
	//===============//
	// debug display //
	//===============//
	//region
	
	int getWaitingTaskCount();
	int getInProgressTaskCount();
	
	/** returns how many chunks are currently queued or in progress, doesn't include N-sized LODs */
	long getQueuedChunkCount();
	/** returns how many N-sized LODs are currently queued or in progress, doesn't include chunks */
	long getQueuedLodCount();
	
	/** 
	 * Used for displaying a progress update to the user. <br>
	 * Only includes chunks that haven't been queued yet, doesn't include N-sized LODs.
	 */
	long getRetrievalEstimatedRemainingChunkCount();
	void setRetrievalEstimatedRemainingChunkCount(long newEstimate);
	
	/** 
	 * Used for displaying a progress update to the user. <br>
	 * Only includes N-sized LODs that haven't been queued yet, doesn't include chunks.
	 */
	long getRetrievalEstimatedRemainingLodCount();
	void setRetrievalEstimatedRemainingLodCount(long newEstimate);

	void addDebugMenuStringsToList(List<String> messageList);
	
	/** Can be used to determine roughly how fast chunks are being retrieved. */
	RollingAverage getRollingAverageChunkGenTimeInMs();
	/** Can be used to determine roughly how fast N-sized LODs are being retrieved. */
	RollingAverage getRollingAverageLodGenTimeInMs();
	
	//endregion
	
	
	
}
