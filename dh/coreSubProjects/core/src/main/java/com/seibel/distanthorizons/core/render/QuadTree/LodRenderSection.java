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

package com.seibel.distanthorizons.core.render.QuadTree;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTransparency;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiDebugWireframeRenderer;
import com.seibel.distanthorizons.coreapi.DependencyInjection.OverrideInjector;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.dataObjects.render.ColumnRenderSource;
import com.seibel.distanthorizons.core.dataObjects.render.columnViews.ColumnRenderView;
import com.seibel.distanthorizons.core.util.RenderDataPointUtil;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.ColumnRenderBufferBuilder;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodQuadBuilder;
import com.seibel.distanthorizons.core.dataObjects.transformers.FullDataToRenderDataTransformer;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.enums.EDhDirection;
import com.seibel.distanthorizons.core.file.fullDatafile.V2.FullDataSourceProviderV2;
import com.seibel.distanthorizons.core.level.IDhClientLevel;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.render.renderer.DebugWireframeHandler;
import com.seibel.distanthorizons.core.render.renderer.IDebugRenderable;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.util.ExceptionUtil;
import com.seibel.distanthorizons.core.util.FullDataPointUtil;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListCheckout;
import com.seibel.distanthorizons.core.util.threading.PriorityTaskPicker;
import com.seibel.distanthorizons.core.util.threading.ThreadPoolUtil;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftClientWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.jetbrains.annotations.Nullable;

import javax.annotation.WillNotClose;
import java.awt.*;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A render section represents an area that could be rendered.
 * For more information see {@link LodQuadTree}.
 */
public class LodRenderSection implements IDebugRenderable, AutoCloseable
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();
	private static final IMinecraftClientWrapper MC = SingletonInjector.INSTANCE.get(IMinecraftClientWrapper.class);
	private static final DebugWireframeHandler DEBUG_RENDERER = SingletonInjector.INSTANCE.get(DebugWireframeHandler.class);

	/** the first 4 terrain column counts are for the child positions */
	private static final int PARENT_COLUMN_COUNT_INDEX = 4;
	private static final int TERRAIN_COLUMN_COUNT_LENGTH = 5;
	
	
	
	public final long pos;
	
	private final IDhClientLevel clientLevel;
	private final IClientLevelWrapper clientLevelWrapper;
	@WillNotClose
	private final FullDataSourceProviderV2 fullDataSourceProvider;
	private final LodQuadTree quadTree;
	
	
	private boolean renderingEnabled = false;
	/** 
	 * Used when a node goes out of render distance
	 * but isn't removed from the underlying quad tree structure. <br><br>
	 * 
	 * In those cases we should act as if the node was removed
	 * for cached render data caching purposes, but not
	 * for re-creating missing nodes.
	 */
	public volatile boolean renderDataDirty = false;
	
	/** 
	 * While terrain is generated a section's data and its neighbors' change many times in a row,
	 * it's enough to build it again once that has calmed down. Only used by the quad tree's tick.
	 */
	private static final long OWN_SETTLE_MS = 300;
	private static final long OWN_MAX_WAIT_MS = 2_000;
	private static final long OTHER_SETTLE_MS = 2_000;
	private static final long OTHER_MAX_WAIT_MS = 10_000;
	private long firstReloadRequestMs = 0;
	private long lastReloadRequestMs = 0;
	/** false if only neighbors have changed, or data this section only summarizes */
	private boolean ownBlocksChanged = false;
	
	public boolean queuedMissingSectionsForRetrieval = false;
	
	/** this reference is necessary so we can determine what VBO to render */
	public volatile LodBufferContainer renderBufferContainer;
	
	/** how many columns have terrain in the uploaded buffers */
	private volatile int[] terrainColumnCounts = new int[TERRAIN_COLUMN_COUNT_LENGTH];
	/** the counts for the buffers that are being built */
	private volatile int[] loadingTerrainColumnCounts;

	
	/** 
	 * Encapsulates everything between pulling data from the database (including neighbors)
	 * up to the point when geometry data is uploaded to the GPU.
	 */
	private final AtomicReference<CompletableFuture<Void>> getAndBuildRenderDataFutureRef = new AtomicReference<>(null);
	
	/** 
	 * used alongside {@link LodRenderSection#getAndBuildRenderDataFutureRef} so we can remove
	 * unnecessary tasks from the executor.
	 */
	private Runnable getAndBuildRenderDataRunnable = null;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	public LodRenderSection(
			long pos, 
			LodQuadTree quadTree, 
			IDhClientLevel clientLevel, FullDataSourceProviderV2 fullDataSourceProvider)
	{
		this.pos = pos;
		this.quadTree = quadTree;
		this.clientLevel = clientLevel;
		this.clientLevelWrapper = clientLevel.getClientLevelWrapper();
		this.fullDataSourceProvider = fullDataSourceProvider;
		
		DEBUG_RENDERER.register(this, Config.Client.Advanced.Debugging.DebugWireframe.showRenderSectionStatus);
	}
	
	//endregion constructor
	
	
	
	//======================================//
	// render data generation and uploading //
	//======================================//
	//region render data uploading
	
	public void requestReload(boolean isNeighbor)
	{
		long now = System.currentTimeMillis();
		if (this.firstReloadRequestMs == 0)
		{
			this.firstReloadRequestMs = now;
		}
		this.lastReloadRequestMs = now;
		this.ownBlocksChanged |= !isNeighbor && DhSectionPos.getDetailLevel(this.pos) == DhSectionPos.SECTION_BLOCK_DETAIL_LEVEL;
		this.renderDataDirty = true;
	}
	/** @return false if the section can be drawn as it is and more changes are likely to follow soon */
	public boolean readyToLoad()
	{
		if (!this.canRender() || this.firstReloadRequestMs == 0)
		{
			return true;
		}
		
		long now = System.currentTimeMillis();
		return now - this.lastReloadRequestMs >= (this.ownBlocksChanged ? OWN_SETTLE_MS : OTHER_SETTLE_MS)
			|| now - this.firstReloadRequestMs >= (this.ownBlocksChanged ? OWN_MAX_WAIT_MS : OTHER_MAX_WAIT_MS);
	}
	public void clearReloadRequest()
	{
		this.firstReloadRequestMs = 0;
		this.ownBlocksChanged = false;
	}
	
	/** @return true if the upload started, false if it wasn't able to for any reason */
	public synchronized boolean uploadRenderDataToGpuAsync()
	{
		if (this.getAndBuildRenderDataFutureRef.get() != null)
		{
			// don't accidentally queue multiple uploads at the same time
			return false;
		}
		
		PriorityTaskPicker.Executor executor = ThreadPoolUtil.getRenderLoadingExecutor();
		if (executor == null || executor.isTerminated())
		{
			return false;
		}
		
		CompletableFuture<Void> future = new CompletableFuture<>();
		future.handle((voidObj, throwable) ->
		{
			// the task is done, we don't need to track these anymore
			this.getAndBuildRenderDataFutureRef.compareAndSet(future, null);
			this.getAndBuildRenderDataRunnable = null;
			
			return null;
		});
		
		try
		{
			// shouldn't happen since this method is synchronized, but just in case
			// make sure we only ever start one upload task
			if (!this.getAndBuildRenderDataFutureRef.compareAndSet(null, future))
			{
				CompletableFuture<Void> oldFuture = this.getAndBuildRenderDataFutureRef.get();
				LodUtil.assertTrue(oldFuture != null, "Concurrency error");
				return true;
			}
			
			
			this.getAndBuildRenderDataRunnable = () ->
			{
				try
				{
					// build LOD data on a DH thread
					try (LodQuadBuilder lodQuadBuilder = this.getAndBuildRenderData())
					{
						if (lodQuadBuilder == null)
						{
							future.complete(null);
							return;
						}
						
						// 3 because that's generally the max needed
						PhantomArrayListCheckout opaqueCheckout = LodQuadBuilder.ARRAY_LIST_POOL.checkoutByteBuffers(3);
						PhantomArrayListCheckout transparentCheckout = LodQuadBuilder.ARRAY_LIST_POOL.checkoutByteBuffers(3);
						PhantomArrayListCheckout withoutSsaoCheckout = LodQuadBuilder.ARRAY_LIST_POOL.checkoutByteBuffers(3);
						
						// create CPU vertex buffers
						ArrayList<ByteBuffer> opaqueBuffers = lodQuadBuilder.makeOpaqueVertexBuffers(opaqueCheckout);
						ArrayList<ByteBuffer> transparentBuffers = lodQuadBuilder.makeTransparentVertexBuffers(transparentCheckout);
						ArrayList<ByteBuffer> withoutSsaoBuffers = lodQuadBuilder.makeWithoutSsaoVertexBuffers(withoutSsaoCheckout);
						
						// uploading will primarily happen on the render thread
						this.uploadToGpuAsync(future, opaqueBuffers, transparentBuffers, withoutSsaoBuffers, lodQuadBuilder.getVertexFormat())
							// Join is used to prevent queuing up potentially thousands of
							// upload tasks (each requiring their own staging buffer)
							// causing an explosion of pooled memory use.
							// This may slow down loading times slightly,
							// but in James' testing CPU usage was still quite high
							// so it shouldn't be a big speed loss for the lower memory cost.
							.join();
						{
							opaqueCheckout.close();
							transparentCheckout.close();
							withoutSsaoCheckout.close();
							
							// the future is passed in separately (IE not using the local var) 
							// to prevent any possible race condition null pointers
							future.complete(null);
						}
					}
				}
				catch (Exception e)
				{
					LOGGER.error("Unexpected issue creating render data for pos: ["+DhSectionPos.toString(this.pos)+"], error: ["+e.getMessage()+"].", e);
					future.completeExceptionally(e);
				}
			};
			executor.execute(this.getAndBuildRenderDataRunnable);
			
			return true;
		}
		catch (RejectedExecutionException ignore)
		{
			future.complete(null);
			
			/* the thread pool was probably shut down because it's size is being changed, just wait a sec and it should be back */
			return false;
		}
	}
	
	
	//=======================//
	// Get LOD ID data       //
	// and build render data //
	//=======================//
	//region
	
	@Nullable
	private synchronized LodQuadBuilder getAndBuildRenderData()
	{
		// one definition for the whole build
		AbstractDhApiRenderDefinition renderDefinition = OverrideInjector.INSTANCE.get(AbstractDhApiRenderDefinition.class);
		try (ColumnRenderSource thisRenderSource = this.getRenderSourceForPos(this.pos, null, renderDefinition))
		{
			if (thisRenderSource == null)
			{
				// nothing needs to be rendered
				return null;
			}
			
			
			// The quad tree caps the detail level for the vertex format,
			// but the format may have changed since this section was loaded.
			// In that case don't render anything, the tree will replace this section.
			byte dataDetailLevel = thisRenderSource.getDataDetailLevel();
			if (dataDetailLevel > LodQuadBuilder.getLowestRenderableDetailLevel(renderDefinition.getTerrainVertexFormat()))
			{
				return null;
			}
			
			boolean enableTransparency = Config.Client.Advanced.Graphics.Quality.transparency.get() == EDhApiTransparency.COMPLETE;
			LodQuadBuilder lodQuadBuilder = LodQuadBuilder.getBuilder(enableTransparency, this.clientLevelWrapper, renderDefinition, dataDetailLevel);
			
			
			// get the adjacent positions
			try (ColumnRenderSource northRenderSource = this.getRenderSourceForPos(this.pos, EDhDirection.NORTH, renderDefinition);
				ColumnRenderSource southRenderSource = this.getRenderSourceForPos(this.pos, EDhDirection.SOUTH, renderDefinition);
				ColumnRenderSource eastRenderSource = this.getRenderSourceForPos(this.pos, EDhDirection.EAST, renderDefinition);
				ColumnRenderSource westRenderSource = this.getRenderSourceForPos(this.pos, EDhDirection.WEST, renderDefinition);
				ColumnRenderSource northWestRenderSource = this.getDiagonalRenderSource(thisRenderSource, EDhDirection.NORTH, EDhDirection.WEST, renderDefinition);
				ColumnRenderSource northEastRenderSource = this.getDiagonalRenderSource(thisRenderSource, EDhDirection.NORTH, EDhDirection.EAST, renderDefinition);
				ColumnRenderSource southWestRenderSource = this.getDiagonalRenderSource(thisRenderSource, EDhDirection.SOUTH, EDhDirection.WEST, renderDefinition);
				ColumnRenderSource southEastRenderSource = this.getDiagonalRenderSource(thisRenderSource, EDhDirection.SOUTH, EDhDirection.EAST, renderDefinition))
			{
				ColumnRenderSource[] adjacentRenderSections = new ColumnRenderSource[EDhDirection.CARDINAL_COMPASS.length];
				adjacentRenderSections[EDhDirection.NORTH.compassIndex] = northRenderSource;
				adjacentRenderSections[EDhDirection.SOUTH.compassIndex] = southRenderSource;
				adjacentRenderSections[EDhDirection.EAST.compassIndex] = eastRenderSource;
				adjacentRenderSections[EDhDirection.WEST.compassIndex] = westRenderSource;

				boolean[] adjIsSameDetailLevel = new boolean[EDhDirection.CARDINAL_COMPASS.length];
				adjIsSameDetailLevel[EDhDirection.NORTH.compassIndex] = this.isAdjacentPosSameDetailLevel(EDhDirection.NORTH);
				adjIsSameDetailLevel[EDhDirection.SOUTH.compassIndex] = this.isAdjacentPosSameDetailLevel(EDhDirection.SOUTH);
				adjIsSameDetailLevel[EDhDirection.EAST.compassIndex] = this.isAdjacentPosSameDetailLevel(EDhDirection.EAST);
				adjIsSameDetailLevel[EDhDirection.WEST.compassIndex] = this.isAdjacentPosSameDetailLevel(EDhDirection.WEST);

				// [west, east][north, south]
				ColumnRenderSource[][] diagonalRenderSections = new ColumnRenderSource[][]
				{
					{ northWestRenderSource, southWestRenderSource },
					{ northEastRenderSource, southEastRenderSource } 
				};
				
				// the render sources are only needed by this synchronous method,
				// then they can be closed
				ColumnRenderBufferBuilder.makeLodRenderData(lodQuadBuilder, thisRenderSource, this.clientLevelWrapper, renderDefinition, adjacentRenderSections, diagonalRenderSections, adjIsSameDetailLevel);
				return lodQuadBuilder;
			}
			catch (Exception e)
			{
				LOGGER.error("Unexpected error while loading LodRenderSection [" + DhSectionPos.toString(this.pos) + "] adjacent data, Error: [" + e.getMessage() + "].", e);
			}
		}
		catch (Exception e)
		{
			LOGGER.error("Unexpected error while loading LodRenderSection ["+DhSectionPos.toString(this.pos)+"], Error: [" + e.getMessage() + "].", e);
		}
		
		return null;
	}
	/** 
	 * async is done so each thread can run without waiting on others 
	 * @param direction the direction to load relative to the given position, null will return the given position
	 */
	private ColumnRenderSource getRenderSourceForPos(long pos, @Nullable EDhDirection direction, AbstractDhApiRenderDefinition renderDefinition) 
	{
		if (direction != null)
		{
			pos = DhSectionPos.getAdjacentPos(pos, direction);
		}
		final long finalPos = pos;
		// neighbors only need their edge facing this section
		EDhDirection adjDirection = (direction == null) ? null : direction.opposite();
		
		
		try (FullDataSourceV2 fullDataSource =
			// no direction means get the center LOD		
			(direction == null)
				? this.fullDataSourceProvider.get(finalPos)
				: this.fullDataSourceProvider.getAdjForDirection(finalPos, adjDirection))
		{
			if (direction == null
				&& fullDataSource != null)
			{
				this.loadingTerrainColumnCounts = countTerrainColumns(fullDataSource);
			}

			ColumnRenderSource columnRenderSource = FullDataToRenderDataTransformer.transformFullDataToRenderSource(fullDataSource, this.clientLevelWrapper, renderDefinition, adjDirection);
			return columnRenderSource;
		}
		catch (Exception e)
		{
			LOGGER.error("Unexpected issue creating render data for pos: ["+DhSectionPos.toString(finalPos)+"], error: ["+e.getMessage()+"].", e);
			return null;
		}
	}
	/** Counts the columns with terrain for each child position and for the parent */
	private static int[] countTerrainColumns(FullDataSourceV2 fullDataSource)
	{
		int[] columnCounts = new int[TERRAIN_COLUMN_COUNT_LENGTH];
		int childWidth = FullDataSourceV2.WIDTH / 2;

		for (int x = 0; x < FullDataSourceV2.WIDTH; x += 2)
		{
			for (int z = 0; z < FullDataSourceV2.WIDTH; z += 2)
			{
				int childIndex = (x / childWidth) + ((z / childWidth) * 2);
				boolean parentColumnHasTerrain = false;

				for (int columnX = x; columnX < x + 2; columnX++)
				{
					for (int columnZ = z; columnZ < z + 2; columnZ++)
					{
						LongArrayList column = fullDataSource.getColumnAtRelPos(columnX, columnZ);
						if (!column.isEmpty()
							&& column.getLong(0) != FullDataPointUtil.EMPTY_DATA_POINT)
						{
							columnCounts[childIndex]++;
							parentColumnHasTerrain = true;
						}
					}
				}

				if (parentColumnHasTerrain)
				{
					columnCounts[PARENT_COLUMN_COUNT_INDEX]++;
				}
			}
		}

		return columnCounts;
	}
	/** Gets the render source diagonal from a sections position */
	private ColumnRenderSource getDiagonalRenderSource(ColumnRenderSource thisRenderSource, EDhDirection northOrSouth, EDhDirection eastOrWest, AbstractDhApiRenderDefinition renderDefinition)
	{
		// fluid diagonals are only used at the block detail level
		if (DhSectionPos.getDetailLevel(this.pos) != DhSectionPos.SECTION_BLOCK_DETAIL_LEVEL)
		{
			return null;
		}
		
		int cornerX = (eastOrWest == EDhDirection.WEST) ? 0 : ColumnRenderSource.WIDTH - 1;
		int cornerZ = (northOrSouth == EDhDirection.NORTH) ? 0 : ColumnRenderSource.WIDTH - 1;
		if (!hasFluid(thisRenderSource, cornerX, cornerZ))
		{
			return null;
		}
		
		long northOrSouthPos = DhSectionPos.getAdjacentPos(this.pos, northOrSouth);
		return this.getRenderSourceForPos(northOrSouthPos, eastOrWest, renderDefinition);
	}
	private static boolean hasFluid(ColumnRenderSource renderSource, int relX, int relZ)
	{
		try (ColumnRenderView columnView = ColumnRenderView.getPooled())
		{
			renderSource.populateColumnView(columnView, relX, relZ);
			for (int i = 0; i < columnView.size; i++)
			{
				long dataPoint = columnView.get(i);
				if (!RenderDataPointUtil.doesDataPointExist(dataPoint)
					|| RenderDataPointUtil.hasZeroHeight(dataPoint))
				{
					break;
				}
				
				if (RenderDataPointUtil.isFluid(dataPoint))
				{
					return true;
				}
			}
		}
		return false;
	}
	private boolean isAdjacentPosSameDetailLevel(EDhDirection direction)
	{
		long adjPos = DhSectionPos.getAdjacentPos(this.pos, direction);
		byte detailLevel = this.quadTree.calcExpectedDetailLevel(new DhBlockPos2D(MC.getPlayerBlockPos()), adjPos);
		detailLevel += DhSectionPos.SECTION_MINIMUM_DETAIL_LEVEL;
		return detailLevel == DhSectionPos.getDetailLevel(this.pos);
	}
	
	//endregion
	
	
	private synchronized CompletableFuture<LodBufferContainer> uploadToGpuAsync(
		CompletableFuture<Void> parentFuture,
		ArrayList<ByteBuffer> opaqueBuffers,
		ArrayList<ByteBuffer> transparentBuffers,
		ArrayList<ByteBuffer> withoutSsaoBuffers,
		EDhApiTerrainVertexFormat vertexFormat)
	{
		CompletableFuture<LodBufferContainer> uploadFuture = LodBufferContainer.tryMakeAndUploadBuffersAsync(
			this.pos, this.clientLevelWrapper, 
			opaqueBuffers, 
			transparentBuffers,
			withoutSsaoBuffers,
			vertexFormat);
		uploadFuture.whenComplete((bufferContainer, e) ->
		{
			try
			{
				// handle errors and early shutdown
				if (e != null)
				{
					if (!ExceptionUtil.isShutdownException(e))
					{
						LOGGER.error("Unexpected issue uploading buffers for pos: [" + DhSectionPos.toString(this.pos) + "], error: [" + e.getMessage() + "].", e);
					}
					
					if (bufferContainer != null)
					{
						// shouldn't happen, but just in case
						bufferContainer.close();
					}
					return;
				}
				
				if (parentFuture.isCancelled()
					// Should fix a bug where a renderer switch happens at just the wrong time.
					|| bufferContainer.isIncompatibleWith(OverrideInjector.INSTANCE.get(AbstractDhApiRenderDefinition.class)))
				{
					// if the parent future was canceled that likely means
					// this LodRenderSection was closed before this point,
					// meaning this buffer will become homeless, 
					// so we need to clean it up here
					bufferContainer.close();
					
					this.renderDataDirty = true;
					return;
				}
				
				// close the old container
				LodBufferContainer oldContainer = this.renderBufferContainer;
				this.renderBufferContainer = bufferContainer.buffersUploaded ? bufferContainer : null;
				this.terrainColumnCounts = this.loadingTerrainColumnCounts;
				if (oldContainer != null)
				{
					oldContainer.close();
				}
				
				// upload complete
				this.renderDataDirty = false;
			}
			catch (Exception finishEx)
			{
				LOGGER.error("Unexpected buffer finish exception: ["+finishEx.getMessage()+"]", finishEx);
			}
		});
		
		return uploadFuture;
	}
	
	//endregion render data uploading
	
	
	
	//=================//
	// rendering state //
	//=================//
	//region
	
	public boolean canRender() { return this.renderBufferContainer != null; }
	/** Returns false if the parent has terrain this section is missing */
	public boolean coversParentTerrain(LodRenderSection parentSection)
	{
		int childIndex = DhSectionPos.getChildIndexOfParent(this.pos);
		return this.terrainColumnCounts[PARENT_COLUMN_COUNT_INDEX] >= parentSection.terrainColumnCounts[childIndex];
	}
	public boolean gpuUploadComplete() 
	{ 
		return this.renderBufferContainer != null
			// render dirty is here so we can trigger new GPU uploads
			// even if the render data is present
			&& !this.renderDataDirty; 
	}
	
	public boolean getRenderingEnabled() { return this.renderingEnabled; }
	public void setRenderingEnabled(boolean enabled) { this.renderingEnabled = enabled;}
	
	public boolean gpuUploadInProgress() { return this.getAndBuildRenderDataFutureRef.get() != null; }
	
	//endregion
	
	
	
	//==============//
	// base methods //
	//==============//
	//region base methods
	
	@Override
	public void debugRender(IDhApiDebugWireframeRenderer renderer)
	{
		Color color = Color.red;
		if (this.renderingEnabled)
		{
			//color = Color.green;
			return;
		}
		else if (this.getAndBuildRenderDataFutureRef.get() != null)
		{
			color = Color.yellow;
		}
		else if (this.canRender())
		{
			//color = Color.cyan;
			return;
		}
		
		int levelMinY = this.clientLevelWrapper.getMinHeight();
		int levelMaxY = this.clientLevelWrapper.getMaxHeight();
		
		// show the wireframe a bit lower than world max height,
		// since most worlds don't render all the way up to the max height
		int levelHeightRange = (levelMaxY - levelMinY);
		int maxY = levelMaxY - (levelHeightRange / 2);
		
		renderer.renderBox(new DebugWireframeHandler.Box(this.pos, levelMinY, maxY, 0.01f, color));
	}
	
	@Override
	public String toString()
	{
		return  "pos=[" + DhSectionPos.toString(this.pos) + "] " +
				"enabled=[" + this.getRenderingEnabled() + "] " +
				"canRender=[" + this.canRender() + "] " +	
				"uploading=[" + this.gpuUploadInProgress() + "] "
				;
	}
	
	@Override
	public void close()
	{
		DEBUG_RENDERER.unregister(this, Config.Client.Advanced.Debugging.DebugWireframe.showRenderSectionStatus);
		
		if (Config.Client.Advanced.Debugging.DebugWireframe.showRenderSectionStatus.get())
		{
			// show a particle for the closed section
			DEBUG_RENDERER.makeParticle(
				new DebugWireframeHandler.BoxParticle(
					new DebugWireframeHandler.Box(this.pos, 128f, 156f, 0.09f, Color.RED.darker()),
					0.5, 32f
				)
			);
		}
		
		
		// render loading is no longer needed
		CompletableFuture<Void> buildFuture = this.getAndBuildRenderDataFutureRef.get();
		if (buildFuture != null)
		{
			// remove the task from our executor if present
			// note: don't cancel the task since that prevents cleanup, we just don't want it to run
			PriorityTaskPicker.Executor renderLoaderExecutor = ThreadPoolUtil.getRenderLoadingExecutor();
			if (renderLoaderExecutor != null 
				&& !renderLoaderExecutor.isTerminated())
			{
				Runnable runnable = this.getAndBuildRenderDataRunnable;
				if (runnable != null)
				{
					renderLoaderExecutor.remove(runnable);
				}
			}
			
			// cancel the future after removing the runnable
			// to make sure the runnable is properly removed
			buildFuture.cancel(true);
		}
		
		
		this.setRenderingEnabled(false);
		LodBufferContainer oldContainer = this.renderBufferContainer;
		this.renderBufferContainer = null;
		if (oldContainer != null)
		{
			oldContainer.close();
		}
		
	}
	
	//endregion base methods
	
	
	
}
