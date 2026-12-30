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

package com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiTerrainBufferContainer;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiVertexBufferWrapper;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3i;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.enums.MinecraftTextFormat;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.logging.f3.F3Screen;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos;
import com.seibel.distanthorizons.core.render.RenderThreadTaskHandler;
import com.seibel.distanthorizons.core.util.ExceptionUtil;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListCheckout;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListPool;
import com.seibel.distanthorizons.core.wrapperInterfaces.IWrapperFactory;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiTerrainContainerUniformBufferWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import com.seibel.distanthorizons.coreapi.DependencyInjection.OverrideInjector;
import com.seibel.distanthorizons.coreapi.util.StringUtil;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Java representation of one or more OpenGL buffers for rendering.
 *
 * @see ColumnRenderBufferBuilder
 */
public class LodBufferContainer implements IDhApiTerrainBufferContainer, AutoCloseable
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();
	
	private static final IWrapperFactory WRAPPER_FACTORY = SingletonInjector.INSTANCE.get(IWrapperFactory.class);
	private static final IMinecraftRenderWrapper MC_RENDER = SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class);
	
	public static final PhantomArrayListPool ARRAY_LIST_POOL = new PhantomArrayListPool("LodBufferContainer");

	/** F3 totals of every uploaded container */
	private static final AtomicLong TOTAL_BYTE_COUNT = new AtomicLong();
	private static final AtomicLong TOTAL_QUAD_COUNT = new AtomicLong();
	private static final AtomicLong TOTAL_BUFFER_COUNT = new AtomicLong();
	
	
	/** the position closest to minimum X/Z infinity and the level's lowest Y */
	public final DhApiVec3i minCornerBlockPos;
	public final long pos;
	private final EDhApiTerrainVertexFormat vertexFormat;
	
	public boolean buffersUploaded = false;

	/** this container's part of the F3 totals */
	private long byteCount = 0;
	private long quadCount = 0;
	private int bufferCount = 0;
	private boolean countedInTotals = false;
	
	/**
	 * final since this whole object would need to be recreated
	 * when the {@link AbstractDhApiRenderDefinition} is changed.
	 */
	private final AbstractDhApiRenderDefinition renderDef = OverrideInjector.INSTANCE.get(AbstractDhApiRenderDefinition.class);
	
	private IDhApiVertexBufferWrapper[] vboOpaqueWrappers;
	private IDhApiVertexBufferWrapper[] vboTransparentWrappers;
	private IDhApiVertexBufferWrapper[] vboWithoutSsaoWrappers;
	
	private final IDhApiTerrainContainerUniformBufferWrapper uniformContainer;
	
	
	
	//==============//
	// constructors //
	//==============//
	//region
	
	private LodBufferContainer(long pos, DhBlockPos minCornerBlockPos, EDhApiTerrainVertexFormat vertexFormat)
	{
		this.pos = pos;
		this.minCornerBlockPos = new DhApiVec3i(minCornerBlockPos.getX(), minCornerBlockPos.getY(), minCornerBlockPos.getZ());
		this.vertexFormat = vertexFormat;
		this.vboOpaqueWrappers = new IDhApiVertexBufferWrapper[0];
		this.vboTransparentWrappers = new IDhApiVertexBufferWrapper[0];
		this.vboWithoutSsaoWrappers = new IDhApiVertexBufferWrapper[0];
		
		this.uniformContainer = this.renderDef.createLodContainerUniformWrapper();
	}
	
	//endregion
	
	
	
	//=========//
	// getters //
	//=========//
	//region
	
	@Override public IDhApiVertexBufferWrapper[] getVboOpaqueWrappers() { return this.vboOpaqueWrappers; }
	@Override public IDhApiVertexBufferWrapper[] getVboTransparentWrappers() { return this.vboTransparentWrappers; }
	@Override public IDhApiVertexBufferWrapper[] getVboWithoutSsaoWrappers() { return this.vboWithoutSsaoWrappers; }
	@Override public IDhApiTerrainContainerUniformBufferWrapper getUniformContainer() { return this.uniformContainer; }
	
	@Override public byte getDetailLevel() 
	{ 
		// subtract DhSectionPos.SECTION_MINIMUM_DETAIL_LEVEL so API users see a 0+ detail level
		// instead of our internal 6+ detail level
		return (byte)(DhSectionPos.getDetailLevel(this.pos) - DhSectionPos.SECTION_MINIMUM_DETAIL_LEVEL); 
	}
	@Override public int getLodPosX() { return DhSectionPos.getX(this.pos); }
	@Override public int getLodPosZ() { return DhSectionPos.getZ(this.pos); }
	
	@Override public DhApiVec3i getMinCornerBlockPos() { return this.minCornerBlockPos; }
	
	public boolean isIncompatibleWith(AbstractDhApiRenderDefinition renderDefinition)
	{
		return this.renderDef != renderDefinition
			|| this.vertexFormat != renderDefinition.getTerrainVertexFormat();
	}

	public static String getDebugMenuString()
	{
		String y = MinecraftTextFormat.YELLOW;
		String cf = MinecraftTextFormat.CLEAR_FORMATTING;

		return "LOD Buffers: "+y+F3Screen.NUMBER_FORMAT.format(TOTAL_BUFFER_COUNT.get())+cf
			+", Quads: "+y+F3Screen.NUMBER_FORMAT.format(TOTAL_QUAD_COUNT.get())+cf
			+", VRAM: "+y+StringUtil.convertBytesToHumanReadable(TOTAL_BYTE_COUNT.get())+cf;
	}
	
	//endregion
	
	
	
	//==================//
	// buffer uploading //
	//==================//
	//region
	
	private void addBufferSizes(ArrayList<ByteBuffer> vertexBuffers)
	{
		for (ByteBuffer vertexBuffer : vertexBuffers)
		{
			int bufferByteCount = vertexBuffer.limit() - vertexBuffer.position();
			this.byteCount += bufferByteCount;
			// 4 vertices per quad
			this.quadCount += (bufferByteCount / this.vertexFormat.bytesPerVertex) / 4;
			this.bufferCount++;
		}
	}
	private synchronized void updateTotals(boolean add)
	{
		// close can run without a counted upload
		if (this.countedInTotals == add)
		{
			return;
		}
		this.countedInTotals = add;

		long sign = add ? 1 : -1;
		TOTAL_BYTE_COUNT.addAndGet(sign * this.byteCount);
		TOTAL_QUAD_COUNT.addAndGet(sign * this.quadCount);
		TOTAL_BUFFER_COUNT.addAndGet(sign * this.bufferCount);
	}

	/** Should be run on a DH thread. */
	public static CompletableFuture<LodBufferContainer> tryMakeAndUploadBuffersAsync(
		long pos, IClientLevelWrapper clientLevelWrapper,
		ArrayList<ByteBuffer> opaqueBuffers,
		ArrayList<ByteBuffer> transparentBuffers,
		ArrayList<ByteBuffer> withoutSsaoBuffers,
		EDhApiTerrainVertexFormat vertexFormat
	)
	{
		// new upload needed
		CompletableFuture<LodBufferContainer> future = new CompletableFuture<>();
		
		
		
		//================//
		// create buffers //
		//================//
		//region
		
		DhBlockPos minCornerBlockPos = new DhBlockPos(
			DhSectionPos.getMinCornerBlockX(pos),
			clientLevelWrapper.getMinHeight(),
			DhSectionPos.getMinCornerBlockZ(pos));
		LodBufferContainer bufferContainer = new LodBufferContainer(pos, minCornerBlockPos, vertexFormat);

		// for the F3 totals
		bufferContainer.addBufferSizes(opaqueBuffers);
		bufferContainer.addBufferSizes(transparentBuffers);
		bufferContainer.addBufferSizes(withoutSsaoBuffers);
		
		// update arrays to contain buffers
		bufferContainer.vboOpaqueWrappers = resizeWrapperArray(bufferContainer.vboOpaqueWrappers, opaqueBuffers.size());
		bufferContainer.vboTransparentWrappers = resizeWrapperArray(bufferContainer.vboTransparentWrappers, transparentBuffers.size());
		bufferContainer.vboWithoutSsaoWrappers = resizeWrapperArray(bufferContainer.vboWithoutSsaoWrappers, withoutSsaoBuffers.size());
		
		PhantomArrayListCheckout opaqueIndexCheckout = ARRAY_LIST_POOL.checkoutByteBuffers(opaqueBuffers.size());
		PhantomArrayListCheckout transparentIndexCheckout = ARRAY_LIST_POOL.checkoutByteBuffers(transparentBuffers.size());
		PhantomArrayListCheckout withoutSsaoIndexCheckout = ARRAY_LIST_POOL.checkoutByteBuffers(withoutSsaoBuffers.size());
		future.thenRun(() -> 
		{
			opaqueIndexCheckout.close();
			transparentIndexCheckout.close();
			withoutSsaoIndexCheckout.close();
		});
		
		// create CPU index buffers if needed.
		// Mac requires separate IBO objects for each VBO when using OpenGL,
		// all other OS's can share a single IBO for quicker loading times
		boolean useSingleIbo = MC_RENDER.useSingleIbo();
		@Nullable ArrayList<ByteBuffer> opaqueIndexBuffers = useSingleIbo ? null : bufferContainer.createIndexBuffers(opaqueIndexCheckout, opaqueBuffers);
		@Nullable ArrayList<ByteBuffer> transparentIndexBuffers = useSingleIbo ? null : bufferContainer.createIndexBuffers(transparentIndexCheckout, transparentBuffers);
		@Nullable ArrayList<ByteBuffer> withoutSsaoIndexBuffers = useSingleIbo ? null : bufferContainer.createIndexBuffers(withoutSsaoIndexCheckout, withoutSsaoBuffers);
		
		//endregion
		
		
		
		//=============//
		// create VBOs //
		//=============//
		//region	
		
		// goes through every quad, so not on the render thread
		int bytesPerVertex = vertexFormat.bytesPerVertex;
		QuadFaceRanges[] opaqueFaceRanges = getFaceRanges(opaqueBuffers, bytesPerVertex);
		QuadFaceRanges[] transparentFaceRanges = getFaceRanges(transparentBuffers, bytesPerVertex);
		QuadFaceRanges[] withoutSsaoFaceRanges = getFaceRanges(withoutSsaoBuffers, bytesPerVertex);
		
		CompletableFuture<Void> createFuture = new CompletableFuture<Void>();
		RenderThreadTaskHandler.INSTANCE.queueRunningOnRenderThread("LodBufferContainer Setup", () ->
		{
			try
			{
				// skip this event if requested
				if (Thread.interrupted()
					|| future.isCancelled())
				{
					throw new InterruptedException();
				}
				
				createBufferWrappers(bufferContainer.renderDef, bufferContainer.vboOpaqueWrappers, opaqueBuffers);
				createBufferWrappers(bufferContainer.renderDef, bufferContainer.vboTransparentWrappers, transparentBuffers);
				createBufferWrappers(bufferContainer.renderDef, bufferContainer.vboWithoutSsaoWrappers, withoutSsaoBuffers);
				
				createFuture.complete(null);
			}
			catch (Exception e)
			{
				if (!ExceptionUtil.isShutdownException(e))
				{
					LOGGER.error("Unexpected issue creating buffers for pos: ["+DhSectionPos.toString(bufferContainer.pos)+"], error: ["+e.getMessage()+"].", e);
				}

				bufferContainer.close();
				createFuture.completeExceptionally(e);
			}
		});
		
		//endregion
		
		
		
		//====================//
		// upload VBOs to GPU //
		//====================//
		//region
		
		createFuture.exceptionally((Throwable e) ->
		{
			// create VBOs failed //
			if (!ExceptionUtil.isShutdownException(e))
			{
				LOGGER.error("Unexpected issue creating buffer [" + bufferContainer.minCornerBlockPos + "], error: [" + e.getMessage() + "].", e);
			}
			
			bufferContainer.close();
			future.completeExceptionally(e);
			return null;
		});
		createFuture.thenRun(() ->
		{
			CompletableFuture<Void> opaqueFuture = uploadBuffersAsync(future, bufferContainer.vboOpaqueWrappers, opaqueBuffers, opaqueIndexBuffers, opaqueFaceRanges, bytesPerVertex);
			CompletableFuture<Void> transparentFuture = uploadBuffersAsync(future, bufferContainer.vboTransparentWrappers, transparentBuffers, transparentIndexBuffers, transparentFaceRanges, bytesPerVertex);
			CompletableFuture<Void> withoutSsaoFuture = uploadBuffersAsync(future, bufferContainer.vboWithoutSsaoWrappers, withoutSsaoBuffers, withoutSsaoIndexBuffers, withoutSsaoFaceRanges, bytesPerVertex);
			CompletableFuture<Void> uploadFuture = CompletableFuture.allOf(opaqueFuture, transparentFuture, withoutSsaoFuture);
			uploadFuture.exceptionally((Throwable e) ->
			{
				// upload failed //
				if (!ExceptionUtil.isShutdownException(e))
				{
					LOGGER.error("Unexpected issue uploading buffer [" + bufferContainer.minCornerBlockPos + "], error: [" + e.getMessage() + "].", e);
				}
				
				bufferContainer.close();
				future.completeExceptionally(e);
				return null;
			});
			uploadFuture.thenRun(() ->
			{
				// upload success //
				bufferContainer.buffersUploaded = true;
				bufferContainer.updateTotals(true);
				future.complete(bufferContainer);
			});
		});
		
		//endregion
		
		
		
		return future;
	}
	
	
	private ArrayList<ByteBuffer> createIndexBuffers(PhantomArrayListCheckout checkout, ArrayList<ByteBuffer> vertexBuffers)
	{
		ArrayList<ByteBuffer> indexBuffers = new ArrayList<>();
		
		for (int i = 0; i < vertexBuffers.size(); i++)
		{
			ByteBuffer vertexBuffer = vertexBuffers.get(i);
			int size = vertexBuffer.limit() - vertexBuffer.position();
			int maxVertexCount = size / this.vertexFormat.bytesPerVertex;
			int quadCount = (maxVertexCount / 4);
			
			ByteBuffer indexBuffer = IndexBufferBuilder.populateBuffer(checkout, i, quadCount);
			indexBuffers.add(indexBuffer);
		}
		
		return indexBuffers;
	}
	
	private static IDhApiVertexBufferWrapper[] resizeWrapperArray(IDhApiVertexBufferWrapper[] vbos, int newSize)
	{
		if (vbos.length == newSize)
		{
			return vbos;
		}
		
		IDhApiVertexBufferWrapper[] newVbos = new IDhApiVertexBufferWrapper[newSize];
		System.arraycopy(vbos, 0, newVbos, 0, Math.min(vbos.length, newSize));
		if (newSize < vbos.length)
		{
			for (int i = newSize; i < vbos.length; i++)
			{
				if (vbos[i] != null)
				{
					vbos[i].close();
				}
			}
		}
		return newVbos;
	}
	
	private static void createBufferWrappers(
		AbstractDhApiRenderDefinition renderDef,
		IDhApiVertexBufferWrapper[] vboWrappers, 
		ArrayList<ByteBuffer> vertexBuffers)
	{
		for (int i = 0; i < vertexBuffers.size(); i++)
		{
			if (i >= vboWrappers.length)
			{
				throw new RuntimeException("Too many vertex buffers!!");
			}
			
			if (vboWrappers[i] == null)
			{
				vboWrappers[i] = renderDef.createVboWrapper("distantHorizons:TerrainRenderer");
			}
		}
	}
	
	private static QuadFaceRanges[] getFaceRanges(ArrayList<ByteBuffer> vertexBuffers, int bytesPerVertex)
	{
		QuadFaceRanges[] faceRanges = new QuadFaceRanges[vertexBuffers.size()];
		for (int i = 0; i < faceRanges.length; i++)
		{
			faceRanges[i] = QuadFaceRanges.of(vertexBuffers.get(i), bytesPerVertex);
		}
		return faceRanges;
	}
	
	/** Index buffers should be null if {@link IMinecraftRenderWrapper#useSingleIbo()} returns true. */
	private static CompletableFuture<Void> uploadBuffersAsync(
		CompletableFuture<LodBufferContainer> parentFuture,
		IDhApiVertexBufferWrapper[] vboWrappers, 
		ArrayList<ByteBuffer> vertexBuffers, @Nullable ArrayList<ByteBuffer> indexBuffers,
		QuadFaceRanges[] faceRangesByBuffer,
		int bytesPerVertex
		)
	{
		ArrayList<CompletableFuture<Void>> uploadFutureList = new ArrayList<>();
		int vboIndex = 0;
		for (int i = 0; i < vertexBuffers.size(); i++)
		{
			if (vboIndex >= vboWrappers.length)
			{
				throw new RuntimeException("Too many vertex buffers!!");
			}
			
			
			
			// final variables for use in lambdas //
			
			final IDhApiVertexBufferWrapper finalVboWrapper = vboWrappers[vboIndex];
			
			final ByteBuffer finalVertexBuffer = vertexBuffers.get(vboIndex);
			// index buffers are optional
			@Nullable final ByteBuffer finalIndexBuffer = (indexBuffers != null) ? indexBuffers.get(vboIndex) : null;
			
			final int finalVertexCount = vertexByteBufferToVertexCount(finalVertexBuffer, bytesPerVertex);
			@Nullable final QuadFaceRanges faceRanges = faceRangesByBuffer[vboIndex];
			
			
			
			//===============//
			// vertex upload //
			//===============//
			//region
			
			CompletableFuture<Void> vertexUploadFuture = new CompletableFuture<>();
			uploadFutureList.add(vertexUploadFuture);
			
			
			RenderThreadTaskHandler.INSTANCE.queueRunningOnRenderThread("LodBufferContainer VBO Upload", () ->
			{
				try
				{
					// skip this event if requested
					if (Thread.interrupted()
						|| parentFuture.isCancelled())
					{
						throw new InterruptedException();
					}
					
					finalVboWrapper.uploadVertexBuffer(finalVertexBuffer, finalVertexCount);
					if (finalVboWrapper instanceof IQuadFaceRangeHolder)
					{
						((IQuadFaceRangeHolder) finalVboWrapper).setFaceRanges(faceRanges);
					}
					vertexUploadFuture.complete(null);
				}
				catch (Exception e)
				{
					LOGGER.error("Failed to upload buffer. Error: [" + e.getMessage() + "].", e);
					vertexUploadFuture.completeExceptionally(e);
				}
			});
			
			//endregion
			
			
			
			//==============//
			// index upload //
			//==============//
			//region
			
			if (finalIndexBuffer != null)
			{
				CompletableFuture<Void> indexUploadFuture = new CompletableFuture<>();
				uploadFutureList.add(indexUploadFuture);
				
				RenderThreadTaskHandler.INSTANCE.queueRunningOnRenderThread("LodBufferContainer IBO Upload", () ->
				{
					try
					{
						// skip this event if requested
						if (Thread.interrupted()
							|| parentFuture.isCancelled())
						{
							throw new InterruptedException();
						}
						
						finalVboWrapper.uploadIndexBuffer(finalIndexBuffer, finalVertexCount);
						indexUploadFuture.complete(null);
					}
					catch (Exception e)
					{
						finalVboWrapper.close();
						indexUploadFuture.completeExceptionally(e);
					}
				});
			}
			//endregion
			
			
			
			vboIndex++;
		}
		
		if (vboIndex < vboWrappers.length)
		{
			throw new RuntimeException("Too few vertex buffers!!");
		}
		
		
		
		// merge futures //
		
		CompletableFuture<?>[] futureArray = new CompletableFuture[uploadFutureList.size()];
		for (int i = 0; i < uploadFutureList.size(); i++)
		{
			futureArray[i] = uploadFutureList.get(i);
		}
		return CompletableFuture.allOf(futureArray);
	}
	
	//endregion
	
	
	
	//================//
	// helper methods //
	//================//
	//region
	
	private static int vertexByteBufferToVertexCount(ByteBuffer buffer, int bytesPerVertex)
	{
		int size = buffer.limit() - buffer.position();
		int vertexCount = size / bytesPerVertex;
		return vertexCount;
	}
	
	/** can be used when debugging */
	public boolean hasNonNullVbos() { return this.vboOpaqueWrappers != null || this.vboTransparentWrappers != null || this.vboWithoutSsaoWrappers != null; }
	
	/** can be used when debugging */
	public int vboBufferCount() 
	{
		int count = 0;
		
		if (this.vboOpaqueWrappers != null)
		{
			count += this.vboOpaqueWrappers.length;
		}
		
		if (this.vboTransparentWrappers != null)
		{
			count += this.vboTransparentWrappers.length;
		}
		
		if (this.vboWithoutSsaoWrappers != null)
		{
			count += this.vboWithoutSsaoWrappers.length;
		}
		
		return count;
	}
	
	//endregion
	
	
	
	//================//
	// base overrides //
	//================//
	//region
	
	/**
	 * This method is called when object is no longer in use.
	 * Called either after uploadBuffers() returned false (On buffer Upload
	 * thread), or by others when the object is not being used. (not in build,
	 * upload, or render state). 
	 */
	@Override
	public void close()
	{
		this.buffersUploaded = false;
		this.updateTotals(false);
		
		RenderThreadTaskHandler.INSTANCE.queueRunningOnRenderThread("LodBufferContainer Close", () -> 
		{
			tryCloseBufferWrapperArray(this.vboOpaqueWrappers);
			tryCloseBufferWrapperArray(this.vboTransparentWrappers);
			tryCloseBufferWrapperArray(this.vboWithoutSsaoWrappers);
			
			this.uniformContainer.close();
		});
	}
	
	private static void tryCloseBufferWrapperArray(@Nullable IDhApiVertexBufferWrapper[] bufferWrappers)
	{
		if (bufferWrappers != null)
		{
			for (int i = 0; i < bufferWrappers.length; i++)
			{
				IDhApiVertexBufferWrapper buffer = bufferWrappers[i];
				bufferWrappers[i] = null;
				if (buffer != null)
				{
					buffer.close();
				}
			}
		}
	}
	
	//endregion
	
	
	
}
