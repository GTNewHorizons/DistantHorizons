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

package com.seibel.distanthorizons.common.render.openGl.glObject.buffer;

import java.nio.ByteBuffer;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiVertexBufferWrapper;
import com.seibel.distanthorizons.common.render.openGl.glObject.GLProxy;
import com.seibel.distanthorizons.common.render.openGl.terrain.GlBlockTextureAtlas;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.IndexBufferBuilder;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.IQuadFaceRangeHolder;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodQuadBuilder;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.QuadFaceRanges;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.render.RenderThreadTaskHandler;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListCheckout;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;

import com.seibel.distanthorizons.api.enums.config.EDhApiGpuUploadMethod;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;

import static com.seibel.distanthorizons.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * This is a container for a OpenGL
 * VBO (Vertex Buffer Object).
 *
 * @author James Seibel
 * @version 11-20-2021
 */
public class GLVertexBuffer extends GLBuffer implements IDhApiVertexBufferWrapper, IQuadFaceRangeHolder
{
	private static final IMinecraftRenderWrapper MC_RENDER = SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class);
	private static final GlBlockTextureAtlas.PixelUploadGlState UPLOAD_GL_STATE = new GlBlockTextureAtlas.PixelUploadGlState();

	/** RGBA16 */
	private static final int RECORD_TEXEL_BYTE_SIZE = 8;
	
	/**
	 * When uploading to a buffer that is too small, recreate it this many times
	 * bigger than the upload payload
	 */
	protected int vertexCount = 0;
	@Override
	public int getVertexCount() { return this.vertexCount; }
	
	/** holds the quad records */
	private int recordTextureId = 0;
	public int getRecordTextureId() { return this.recordTextureId; }
	
	private QuadFaceRanges faceRanges = null;
	@Override
	public void setFaceRanges(QuadFaceRanges faceRanges) { this.faceRanges = faceRanges; }
	/** null if everything has to be drawn */
	public QuadFaceRanges getFaceRanges() { return this.faceRanges; }

	
	private GlQuadIndexBuffer quadIBO = null;
	private static GlQuadIndexBuffer GLOBAL_QUAD_IBO = null;
	public GlQuadIndexBuffer getQuadIBO()
	{
		if (MC_RENDER.useSingleIbo())
		{
			return GLOBAL_QUAD_IBO;
		}
		else
		{
			return this.quadIBO;
		}
	}
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	static
	{
		if (MC_RENDER.useSingleIbo())
		{
			RenderThreadTaskHandler.INSTANCE.queueRunningOnRenderThread("Global IBO Creation", () ->
			{
				try (PhantomArrayListCheckout checkout = LodBufferContainer.ARRAY_LIST_POOL.checkoutByteBuffers(1))
				{
					GLOBAL_QUAD_IBO = new GlQuadIndexBuffer();
					
					int maxSize = LodQuadBuilder.getMaxBufferByteSize();
					int maxVertexCount = maxSize / LodQuadBuilder.BYTES_PER_VERTEX;
					int maxQuadCount = (maxVertexCount / 4);
					
					ByteBuffer buffer = IndexBufferBuilder.populateBuffer(checkout, 0, maxQuadCount);
					GLOBAL_QUAD_IBO.upload(buffer, maxQuadCount);
				}
			});
		}
	}
	
	public GLVertexBuffer() { this(GLProxy.getInstance().getGpuUploadMethod() == EDhApiGpuUploadMethod.BUFFER_STORAGE); }
	public GLVertexBuffer(boolean isBufferStorage) { super(isBufferStorage); }
	
	//endregion
	
	
	
	//======================//
	// uploading/destroying //
	//======================//
	//region
	
	@Override
	public int getBufferBindingTarget() { return GL15.GL_ARRAY_BUFFER; }
	
	@Override
	public void uploadVertexBuffer(ByteBuffer buffer, int vertexCount)
	{
		// only quad records are this small
		if (buffer.limit() - buffer.position() == vertexCount * EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META.bytesPerVertex)
		{
			this.uploadRecordTexture(buffer);
			this.vertexCount = vertexCount;
			return;
		}

		EDhApiGpuUploadMethod uploadMethod = GLProxy.getInstance().getGpuUploadMethod();
		int maxBufferSize = LodQuadBuilder.getMaxBufferByteSize();
		this.uploadBuffer(buffer, vertexCount, uploadMethod, maxBufferSize);
	}
	/** the GL buffer itself stays empty */
	private void uploadRecordTexture(ByteBuffer buffer)
	{
		// can happen if the buffer was deleted previously
		if (this.id == 0)
		{
			this.destroyOldAndCreate(this.bufferStorage);
		}

		Integer textureId = BUFFER_ID_TO_RECORD_TEXTURE_ID.get(this.id);
		if (textureId == null)
		{
			textureId = LWJGL.glGenTextures();
			BUFFER_ID_TO_RECORD_TEXTURE_ID.put(this.id, textureId);
		}
		this.recordTextureId = textureId;


		int startPosition = buffer.position();
		int byteCount = buffer.limit() - startPosition;
		int texelCount = byteCount / RECORD_TEXEL_BYTE_SIZE;
		int fullRowCount = texelCount / LodQuadBuilder.RECORD_TEXTURE_WIDTH;
		int lastRowTexelCount = texelCount % LodQuadBuilder.RECORD_TEXTURE_WIDTH;
		int rowByteSize = LodQuadBuilder.RECORD_TEXTURE_WIDTH * RECORD_TEXEL_BYTE_SIZE;
		int rowsPerWrite = shouldUploadToGpuInChunks(byteCount) ? (MAC_UPLOAD_CHUNK_BYTES / rowByteSize) : fullRowCount;

		UPLOAD_GL_STATE.saveState();
		LWJGL.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
		LWJGL.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
		LWJGL.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
		LWJGL.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
		LWJGL.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);

		int width = Math.min(texelCount, LodQuadBuilder.RECORD_TEXTURE_WIDTH);
		int height = fullRowCount + ((lastRowTexelCount != 0) ? 1 : 0);
		LWJGL.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA16, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, (ByteBuffer) null);
		LWJGL.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);

		for (int row = 0; row < fullRowCount; row += rowsPerWrite)
		{
			int rowCount = Math.min(rowsPerWrite, fullRowCount - row);
			buffer.position(startPosition + (row * rowByteSize));
			LWJGL.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, row, LodQuadBuilder.RECORD_TEXTURE_WIDTH, rowCount, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, buffer);

			// same as GLBuffer's chunked uploads
			if (row + rowCount < fullRowCount)
			{
				LWJGL.glFlush();
			}
		}

		if (lastRowTexelCount != 0)
		{
			buffer.position(startPosition + (fullRowCount * rowByteSize));
			LWJGL.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, fullRowCount, lastRowTexelCount, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, buffer);
		}

		buffer.position(startPosition);
		UPLOAD_GL_STATE.close();
	}
	
	/**
	 * bufferSize is the number of shared verticies. <br>
	 * This number will be higher when actually rendered since each box's face needs 2 triangles 
	 * with 2 shared verticies. 
	 */
	public void uploadBuffer(ByteBuffer byteBuffer, int vertexCount, EDhApiGpuUploadMethod uploadMethod, int maxExpansionSize)
	{
		if (vertexCount < 0)
		{
			throw new IllegalArgumentException("vertexCount is negative!");
		}
		
		// If size is zero, just ignore it.
		if (byteBuffer.limit() - byteBuffer.position() != 0)
		{
			super.uploadBuffer(byteBuffer, uploadMethod, maxExpansionSize, uploadMethod.useBufferStorage ? 0 : GL15.GL_STATIC_DRAW);
		}
		
		this.vertexCount = vertexCount;
	}
	
	
	@Override
	public void uploadIndexBuffer(ByteBuffer buffer, int vertexCount)
	{
		if (MC_RENDER.useSingleIbo())
		{
			// ignore index uploading when running a single IBO
			return;
		}
		
		// If size is zero, just ignore it.
		if (vertexCount == 0)
		{
			return;
		}
		
		
		
		if (this.quadIBO != null)
		{
			this.quadIBO.close();
		}
		
		this.quadIBO = new GlQuadIndexBuffer();
		
		int quadCount = (vertexCount / 4);
		this.quadIBO.upload(buffer, quadCount);
	}
	
	//endregion
	
	
	
	//================//
	// base overrides //
	//================//
	//region
	
	@Override
	public void close() { this.destroyAsync(); }
	@Override
	public void destroyAsync()
	{
		super.destroyAsync();
		if (this.quadIBO != null)
		{
			this.quadIBO.destroyAsync();
		}
		this.vertexCount = 0;
	}
	
	//endregion
	
	
	
}