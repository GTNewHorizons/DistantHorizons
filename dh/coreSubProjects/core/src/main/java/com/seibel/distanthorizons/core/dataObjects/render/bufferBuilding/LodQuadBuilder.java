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

import java.nio.ByteBuffer;
import java.util.*;

import com.seibel.distanthorizons.api.enums.config.EDhApiGrassSideRendering;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiBlockMaterial;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiDebugRendering;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dataObjects.render.textures.BlockRenderSet;
import com.seibel.distanthorizons.core.dataObjects.render.textures.DhBlockModelQuad;
import com.seibel.distanthorizons.core.dataObjects.render.textures.DhModelQuadTable;
import com.seibel.distanthorizons.core.dataObjects.render.textures.SideShape;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.enums.EDhDirection;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.util.LodUtil;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.ByteBufferCheckoutWrapper;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListCheckout;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListPool;
import com.seibel.distanthorizons.coreapi.util.BitShiftUtil;
import com.seibel.distanthorizons.coreapi.util.ColorUtil;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import it.unimi.dsi.fastutil.longs.LongArrays;
import org.jetbrains.annotations.Nullable;

/**
 * Used to create the quads before they are converted to render-able buffers. <br><br>
 *
 * Note: the magic number 6 you see throughout this method represents the number of sides on a cube.
 */
public class LodQuadBuilder implements AutoCloseable
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();
	private static final IMinecraftRenderWrapper MC_RENDER = SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class);
	
	/** ThreadLocal is the simplest way to allow each LOD loading thread to have their own builder */
	private static final ThreadLocal<LodQuadBuilder> THREAD_LOCAL = ThreadLocal.withInitial(LodQuadBuilder::new);
	
	public static final PhantomArrayListPool ARRAY_LIST_POOL = new PhantomArrayListPool("LodQuadBuilder");
	
	/** used to size index buffers */
	public static final int BYTES_PER_VERTEX = EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE.bytesPerVertex;
	public static final int BYTES_PER_QUAD = BYTES_PER_VERTEX * 4;
	/**
	 * Blocks and models share the same vertex buffers and draw call,
	 * so these tell the shader to use the vertex's u/v or the box face mapping
	 */
	private static final byte VERTEX_UV_FLAG                =      0b1;
	private static final byte BOX_FACE_UV_FLAG              =      0b0;
	/** quad record flags (bits 3-4), bits 0-2 contain direction data */
	private static final int RECORD_MODEL_FLAG              =  0b1000;
	private static final int RECORD_MODEL_UV_FLAG           = 0b10000;
	
	private static final int RECORD_BLOCK_ID_MASK = 0xFFFFFF;
	private static final int RECORD_MATERIAL_SHIFT = 24;
	/** 10 bit signed, in 256ths of a block */
	private static final int RECORD_PLANT_OFFSET_MASK = 0x3FF;
	private static final int RECORD_PLANT_OFFSET_Y_SHIFT = 10;
	private static final int RECORD_PLANT_OFFSET_Z_SHIFT = 20;
	private static final int RECORD_DIRECTION_AND_FLAGS_SHIFT = 8;
	/** the column detail level is stored in the last word's upper padding */
	private static final int RECORD_DETAIL_LEVEL_SHIFT = 16;
	/** model records store their height minus 1 */
	private static final int RECORD_MODEL_HEIGHT_SHIFT = 24;
	/** drops are stored in 256ths of a block */
	private static final int CORNER_UNITS_PER_DROP = DhBlockModelQuad.CORNER_UNITS_PER_BLOCK / FluidSurfaceUtil.DROP_UNITS_PER_BLOCK;
	/** the quads the index buffer covers, 32 bytes each */
	private static final int MAX_RECORD_BUFFER_BYTE_SIZE = 32_768 * 32;
	/** in texels, the same as DH_QUAD_RECORD_TEXTURE_WIDTH in terrain_decode.glsl */
	public static final int RECORD_TEXTURE_WIDTH = 1024;
	
	/**
	 * The lowest detail (highest numerical) LOD column detail level the 16 bit block position vertex formats can render. <br><br>
	 *
	 * Those formats store block positions relative to the render section's min corner in shorts,
	 * and a section is 64 columns wide, so at detail level 8 a section is 16,384 blocks wide.<br><br>
	 *
	 * {@link EDhApiTerrainVertexFormat#INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META} stores
	 * column units and the detail level instead, so it isn't limited by this.
	 *
	 * @see LodQuadBuilder#getLowestRenderableDetailLevel(EDhApiTerrainVertexFormat)
	 */
	public static final byte MAX_BLOCK_POSITION_SHORT_DETAIL_LEVEL = 8;
	
	public static final int[][][] DIRECTION_VERTEX_IBO_QUAD = new int[][][]
	//region
		{
			// X,Z //
			{ // UP
				{1, 0}, // 0
				{1, 1}, // 1
				{0, 1}, // 2
				{0, 0}, // 3
			},
			{ // DOWN
				{0, 0}, // 0
				{0, 1}, // 1
				{1, 1}, // 2
				{1, 0}, // 3
			},
			
			// X,Y //
			{ // NORTH
				{0, 0}, // 0
				{0, 1}, // 1
				{1, 1}, // 2
				
				{1, 0}, // 3
			},
			{ // SOUTH
				{1, 0}, // 0
				{1, 1}, // 1
				{0, 1}, // 2
				
				{0, 0}, // 3
			},
			
			// Z,Y //
			{ // WEST
				{0, 0}, // 0
				{1, 0}, // 1
				{1, 1}, // 2
				
				{0, 1}, // 3
			},
			{ // EAST
				{0, 1}, // 0
				{1, 1}, // 1
				{1, 0}, // 2
				
				{0, 0}, // 3
			},
		};
	//endregion
	
	
	
	@SuppressWarnings("unchecked")
	private final ArrayList<BufferQuad>[] opaqueQuads = (ArrayList<BufferQuad>[]) new ArrayList[6];
	@SuppressWarnings("unchecked")
	private final ArrayList<BufferQuad>[] transparentQuads = (ArrayList<BufferQuad>[]) new ArrayList[6];
	/** model quads are never merged */
	private final ArrayList<BufferQuad> opaqueModelQuads = new ArrayList<>();
	private final ArrayList<BufferQuad> transparentModelQuads = new ArrayList<>();
	/** opaque model quads drawn after SSAO */
	private final ArrayList<BufferQuad> modelQuadsWithoutSsao = new ArrayList<>();
	/** the buffers without SSAO only hold model quads */
	@SuppressWarnings("unchecked")
	private static final ArrayList<BufferQuad>[] NO_BOX_QUADS = (ArrayList<BufferQuad>[]) new ArrayList[0];
	
	/** 
	 * Caching the BufferQuad objects reduces overhead slightly. <br>
	 * Caching is handled per builder (vs globally in {@link BufferQuad} itself) 
	 * to prevent concurrency overhead.
	 */
	private final ArrayList<BufferQuad> bufferQuadCacheList = new ArrayList<>();
	
	private boolean doTransparency;
	private IClientLevelWrapper clientLevelWrapper;
	/** read once per build */
	private final float[] shadeByFaceIndex = new float[6];
	
	private EDhApiDebugRendering debugRenderingMode;
	private EDhApiGrassSideRendering grassSideRenderingMode;
	
	private int premergeCount = 0;
	private EDhApiTerrainVertexFormat vertexFormat;
	/** the LOD column detail level of the quads being built */
	private byte detailLevel;
	/** how many blocks wide a column is at {@link #detailLevel} */
	private int columnBlockWidth;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	private LodQuadBuilder() 
	{
		for (int i = 0; i < 6; i++)
		{
			this.opaqueQuads[i] = new ArrayList<>();
			this.transparentQuads[i] = new ArrayList<>();
		}
	}
	
	/**
	 * @throws IllegalArgumentException if the detail level is too low for the render definition's vertex format
	 * @see LodQuadBuilder#getLowestRenderableDetailLevel(EDhApiTerrainVertexFormat)
	 */
	public static LodQuadBuilder getBuilder(
		boolean doTransparency, IClientLevelWrapper clientLevelWrapper, 
		AbstractDhApiRenderDefinition renderDefinition, byte detailLevel)
	{
		LodQuadBuilder builder = THREAD_LOCAL.get();
		builder.set(doTransparency, clientLevelWrapper, renderDefinition, detailLevel);
		return builder;
	}
	private void set(boolean doTransparency, IClientLevelWrapper clientLevelWrapper, AbstractDhApiRenderDefinition renderDefinition, byte detailLevel)
	{
		EDhApiTerrainVertexFormat vertexFormat = renderDefinition.getTerrainVertexFormat();
		
		if (detailLevel < LodUtil.BLOCK_DETAIL_LEVEL)
		{
			throw new IllegalArgumentException(
				"Invalid Detail level [" + detailLevel + "] provided, " +
				"detail levels must be [" + LodUtil.BLOCK_DETAIL_LEVEL + "] or higher."
			);
		}
		else if (detailLevel > getLowestRenderableDetailLevel(vertexFormat))
		{
			throw new IllegalArgumentException(
				"Detail level [" + detailLevel + "] can't be rendered with the vertex format [" + vertexFormat + "], " +
				"the lowest renderable detail level is [" + getLowestRenderableDetailLevel(vertexFormat) + "]."
			);
		}
		
		this.doTransparency = doTransparency;
		
		this.clientLevelWrapper = clientLevelWrapper;
		for (EDhDirection direction : EDhDirection.ALL)
		{
			this.shadeByFaceIndex[direction.faceIndex] = clientLevelWrapper.getShade(direction);
		}
		
		this.debugRenderingMode = Config.Client.Advanced.Debugging.debugRenderingColors.get();
		this.grassSideRenderingMode = Config.Client.Advanced.Graphics.Quality.grassSideRendering.get();
		this.vertexFormat = vertexFormat;
		this.detailLevel = detailLevel;
		this.columnBlockWidth = BitShiftUtil.powerOfTwo(detailLevel);
		
		this.premergeCount = 0;
	}
	
	//endregion constructor
	
	
	
	//===========//
	// add quads //
	//===========//
	//region add quads
	
	public void addQuadAdj(
		EDhDirection dir, 
		short x, short y, short z,
		short width, short height,
		int color, short faceTextureId,
		byte irisBlockMaterialId, int blockId, byte skyLight, byte blockLight, short topDrops, @Nullable BlockRenderSet waterloggedModelSet, boolean usesModelUv)
	{
		if (dir == EDhDirection.DOWN)
		{
			throw new IllegalArgumentException("addQuadAdj() is only for adj direction! Not UP or Down!");
		}
		
		
		ArrayList<BufferQuad> quadList;
		if (this.doTransparency && ColorUtil.getAlpha(color) < 255)
		{
			quadList = this.transparentQuads[dir.faceIndex];
		}
		else
		{
			quadList = this.opaqueQuads[dir.faceIndex]; 
		}
		
		// water is cut around the model inside it
		SideShape modelSideShape = (waterloggedModelSet != null) ? waterloggedModelSet.getSideShape(dir) : null;
		if (modelSideShape != null)
		{
			// the model covers the whole side
			if (modelSideShape.uncoveredFacePiece == null)
			{
				return;
			}
			
			// the piece is in its block's own position
			short blockX = (dir == EDhDirection.EAST) ? (short) (x - width) : x;
			short blockZ = (dir == EDhDirection.SOUTH) ? (short) (z - width) : z;
			for (int pieceMaxY = y + height; pieceMaxY > y; pieceMaxY -= this.columnBlockWidth)
			{
				short pieceMinY = (short) Math.max(pieceMaxY - this.columnBlockWidth, y);
				BufferQuad pieceQuad = this.getOrCreateBufferQuad();
				pieceQuad.set(blockX, pieceMinY, blockZ, (short) 1, (short) (pieceMaxY - pieceMinY), color, faceTextureId, irisBlockMaterialId, blockId, skyLight, blockLight, dir);
				pieceQuad.modelQuad = modelSideShape.uncoveredFacePiece;
				// only the top piece is lowered
				pieceQuad.topDrops = (pieceMaxY == y + height) ? topDrops : 0;
				quadList.add(pieceQuad);
			}
			return;
		}
		
		BufferQuad quad = this.getOrCreateBufferQuad();
		quad.set(x, y, z, width, height, color, faceTextureId, irisBlockMaterialId, blockId, skyLight, blockLight, dir);
		quad.topDrops = topDrops;
		quad.usesModelUv = usesModelUv;
		if (!quadList.isEmpty()
			&& (
				quadList.get(quadList.size() - 1).tryMerge(quad, BufferMergeDirectionEnum.EastWest, this.detailLevel)
				|| quadList.get(quadList.size() - 1).tryMerge(quad, BufferMergeDirectionEnum.NorthSouthOrUpDown, this.detailLevel))
			)
		{
			this.premergeCount++;
			return;
		}
		
		quadList.add(quad);
	}
	
	// XZ
	public void addQuadUp(
		short minX, short maxY, short minZ, 
		short blockWidth, 
		int color, short faceTextureId,
		byte irisBlockMaterialId, int blockId, 
		byte skylight, byte blocklight, short topDrops)
	{
		boolean isTransparent = (this.doTransparency && ColorUtil.getAlpha(color) < 255);
		ArrayList<BufferQuad> quadList = isTransparent 
				? this.transparentQuads[EDhDirection.UP.faceIndex] 
				: this.opaqueQuads[EDhDirection.UP.faceIndex];
		
		BufferQuad quad = this.getOrCreateBufferQuad();
		quad.set(minX, maxY, minZ, blockWidth, blockWidth, color, faceTextureId, irisBlockMaterialId, blockId, skylight, blocklight, EDhDirection.UP);
		quad.topDrops = topDrops;
		quadList.add(quad);
	}
	
	public void addQuadDown(
		short x, short y, short z, 
		short blockWidth, 
		int color, short faceTextureId,
		byte irisBlockMaterialId, int blockId, 
		byte skylight, byte blocklight)
	{
		ArrayList<BufferQuad> quadArray = (this.doTransparency && ColorUtil.getAlpha(color) < 255)
				? this.transparentQuads[EDhDirection.DOWN.faceIndex]
				: this.opaqueQuads[EDhDirection.DOWN.faceIndex];
		
		BufferQuad quad = this.getOrCreateBufferQuad();
		quad.set(x, y, z, blockWidth, blockWidth, color, faceTextureId, irisBlockMaterialId, blockId, skylight, blocklight, EDhDirection.DOWN);
		quadArray.add(quad);
	}
	
	public void addModelQuad(
		DhBlockModelQuad modelQuad,
		short x, short y, short z, short height,
		int offsetX256, int offsetY256, int offsetZ256,
		int color, short textureTileId,
		byte irisBlockMaterialId, int blockId,
		byte skylight, byte blocklight)
	{
		ArrayList<BufferQuad> quadList;
		if (this.doTransparency && ColorUtil.getAlpha(color) < 255)
		{
			quadList = this.transparentModelQuads;
		}
		else
		{
			// quads vanilla draws without ambient occlusion skip SSAO
			quadList = modelQuad.ambientOcclusion ? this.opaqueModelQuads : this.modelQuadsWithoutSsao;
		}
		
		BufferQuad quad = this.getOrCreateBufferQuad();
		quad.set(x, y, z, (short) 1, height, color, textureTileId, irisBlockMaterialId, blockId, skylight, blocklight, modelQuad.shadeDirection);
		quad.modelQuad = modelQuad;
		quad.modelOffsetX256 = offsetX256;
		quad.modelOffsetY256 = offsetY256;
		quad.modelOffsetZ256 = offsetZ256;
		quadList.add(quad);
	}
	
	//endregion add quads
	
	
	
	//=================//
	// data finalizing //
	//=================//
	//region data finalizing
	
	/** Uses Greedy meshing to merge this builder's Quads. */
	public void mergeQuads()
	{
		long mergeCount = 0; // can be used for debugging
		long preQuadsCount = this.getCurrentOpaqueQuadsCount() + this.getCurrentTransparentQuadsCount();
		if (preQuadsCount <= 1)
		{
			return;
		}
		
		for (int directionIndex = 0; directionIndex < 6; directionIndex++)
		{
			mergeCount += mergeQuadsInternal(this.opaqueQuads, directionIndex, BufferMergeDirectionEnum.EastWest, this.detailLevel);
			if (this.doTransparency)
			{
				mergeCount += mergeQuadsInternal(this.transparentQuads, directionIndex, BufferMergeDirectionEnum.EastWest, this.detailLevel);
			}
			
			
			// only run the second merge if the face is the top or bottom
			if (directionIndex == EDhDirection.UP.faceIndex 
				|| directionIndex == EDhDirection.DOWN.faceIndex)
			{
				mergeCount += mergeQuadsInternal(this.opaqueQuads, directionIndex, BufferMergeDirectionEnum.NorthSouthOrUpDown, this.detailLevel);
				if (this.doTransparency)
				{
					mergeCount += mergeQuadsInternal(this.transparentQuads, directionIndex, BufferMergeDirectionEnum.NorthSouthOrUpDown, this.detailLevel);
				}
			}
		}
		
		//long postQuadsCount = this.getCurrentOpaqueQuadsCount() + this.getCurrentTransparentQuadsCount();
		//LOGGER.trace("Merged "+mergeCount+"/"+preQuadsCount+"("+(mergeCount / (double) preQuadsCount)+") quads");
	}
	
	/** Sorts by the pre-computed sort keys, equal quads keep their order */
	private static void sortQuads(ArrayList<BufferQuad> quads, BufferMergeDirectionEnum mergeDirection)
	{
		BufferQuad[] unsortedQuads = quads.toArray(new BufferQuad[0]);
		long[] sortKeys = new long[unsortedQuads.length];
		int[] sortedOrder = new int[unsortedQuads.length];
		for (int i = 0; i < unsortedQuads.length; i++)
		{
			sortKeys[i] = (mergeDirection == BufferMergeDirectionEnum.EastWest)
				? unsortedQuads[i].sortKeyEastWest
				: unsortedQuads[i].sortKeyNorthSouth;
			sortedOrder[i] = i;
		}
		
		LongArrays.radixSortIndirect(sortedOrder, sortKeys, true);
		for (int i = 0; i < unsortedQuads.length; i++)
		{
			quads.set(i, unsortedQuads[sortedOrder[i]]);
		}
	}
	
	/** Merges all of this builder's quads for the given directionIndex (up, down, left, etc.) in the given direction */
	private static long mergeQuadsInternal(ArrayList<BufferQuad>[] list, int directionIndex, BufferMergeDirectionEnum mergeDirection, byte detailLevel)
	{
		if (list[directionIndex].size() <= 1)
		{
			return 0;
		}
		
		sortQuads(list[directionIndex], mergeDirection);
		
		long mergeCount = 0;
		ListIterator<BufferQuad> iter = list[directionIndex].listIterator();
		BufferQuad currentQuad = iter.next();
		while (iter.hasNext())
		{
			BufferQuad nextQuad = iter.next();
			
			if (currentQuad.tryMerge(nextQuad, mergeDirection, detailLevel))
			{
				// merge successful, attempt to merge the next quad
				mergeCount++;
				iter.set(null);
			}
			else
			{
				// merge fail, move on to the next quad
				currentQuad = nextQuad;
			}
		}
		list[directionIndex].removeIf(Objects::isNull);
		return mergeCount;
	}
	
	//endregion data finalizing
	
	
	
	//==============//
	// buffer setup //
	//==============//
	//region buffer setup
	
	public ArrayList<ByteBuffer> makeOpaqueVertexBuffers(PhantomArrayListCheckout checkout) { return this.makeVertexBuffers(checkout, this.opaqueQuads, this.opaqueModelQuads); }
	public ArrayList<ByteBuffer> makeTransparentVertexBuffers(PhantomArrayListCheckout checkout) { return this.makeVertexBuffers(checkout, this.transparentQuads, this.transparentModelQuads); }
	public ArrayList<ByteBuffer> makeWithoutSsaoVertexBuffers(PhantomArrayListCheckout checkout) { return this.makeVertexBuffers(checkout, NO_BOX_QUADS, this.modelQuadsWithoutSsao); }
	private ArrayList<ByteBuffer> makeVertexBuffers(PhantomArrayListCheckout checkout, ArrayList<BufferQuad>[] quadList, ArrayList<BufferQuad> modelQuadList)
	{
		ArrayList<ByteBuffer> byteBufferList = new ArrayList<>(3);
		
		int byteBufferSize = getMaxBufferByteSize();
		if (this.vertexFormat == EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META)
		{
			byteBufferSize = MAX_RECORD_BUFFER_BYTE_SIZE;
		}
		
		ByteBuffer buffer = null;
		// the box face directions, then the model quads
		for (int listIndex = 0; listIndex <= quadList.length; listIndex++)
		{
			ArrayList<BufferQuad> quads = (listIndex < quadList.length) ? quadList[listIndex] : modelQuadList;
			
			// ignore empty directions
			if (quads.isEmpty())
			{
				continue;
			}
			
			// put all the quads in this direction into the buffer
			for (int quadIndex = 0; quadIndex < quads.size(); quadIndex++)
			{
				// if this is the first iteration or the buffer is full, 
				// create a new buffer
				if (buffer == null 
					|| buffer.remaining() < this.vertexFormat.bytesPerVertex * 4)
				{
					if ((byteBufferList.size() + 1) > checkout.getByteBufferWrapperCount())
					{
						ByteBufferCheckoutWrapper wrapper = new ByteBufferCheckoutWrapper(byteBufferSize);
						checkout.addByteBufferWrapper(wrapper);
						buffer = wrapper.buffer;
					}
					else
					{
						buffer = checkout.getByteBuffer(byteBufferList.size(), byteBufferSize);
					}
					
					byteBufferList.add(buffer);
				}
				
				this.putQuad(buffer, quads.get(quadIndex));
			}
		}
		
		// rewind all the buffers so they can be read from
		for (int i = 0; i < byteBufferList.size(); i++)
		{
			buffer = byteBufferList.get(i);
			buffer.limit(buffer.position());
			buffer.rewind();
		}
		
		return byteBufferList;
	}
	
	private void putQuad(ByteBuffer bb, BufferQuad quad)
	{
		if (quad.modelQuad != null)
		{
			if (this.vertexFormat == EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META)
			{
				this.putModelRecord(bb, quad);
			}
			else
			{
				this.putModelQuad(bb, quad);
			}
			return;
		}
		
		int[][] quadBase = DIRECTION_VERTEX_IBO_QUAD[quad.direction.faceIndex];
		short widthEastWest = quad.widthEastWest;
		short widthNorthSouth = quad.widthNorthSouthOrHeight;
		byte normalIndex = (byte) quad.direction.faceIndex;
		EDhDirection.Axis axis = quad.direction.axis;
		// records store the corner colors and drops once per quad
		int topColor = quad.color;
		int bottomColor = quad.color;
		int cornerDrops = 0;
		for (int i = 0; i < quadBase.length; i++)
		{
			// dx and dz are in column units, dy is in blocks
			int dx, dy, dz;
			int mx, my, mz;
			switch (axis)
			{
				case X: // ZY
					dx = 0;
					dy = quadBase[i][1] == 1 ? widthNorthSouth : 0;
					dz = quadBase[i][0] == 1 ? widthEastWest : 0;
					mx = 0;
					my = quadBase[i][1] == 1 ? 1 : -1;
					mz = quadBase[i][0] == 1 ? 1 : -1;
					break;
				case Y: // XZ
					dx = quadBase[i][0] == 1 ? widthEastWest : 0;
					dy = 0;
					dz = quadBase[i][1] == 1 ? widthNorthSouth : 0;
					mx = quadBase[i][0] == 1 ? 1 : -1;
					my = 0;
					mz = quadBase[i][1] == 1 ? 1 : -1;
					break;
				case Z: // XY
					dx = quadBase[i][0] == 1 ? widthEastWest : 0;
					dy = quadBase[i][1] == 1 ? widthNorthSouth : 0;
					dz = 0;
					mx = quadBase[i][0] == 1 ? 1 : -1;
					my = quadBase[i][1] == 1 ? 1 : -1;
					mz = 0;
					break;
				default:
					throw new IllegalArgumentException("Invalid Axis enum: " + axis);
			}
			
			
			int color = quad.color;
			
			int drop = 0;
			if (quad.topDrops != 0 && (quad.direction == EDhDirection.UP || dy > 0))
			{
				boolean isMaxX = (quad.direction == EDhDirection.EAST) || dx > 0;
				boolean isMaxZ = (quad.direction == EDhDirection.SOUTH) || dz > 0;
				drop = FluidSurfaceUtil.getCornerDrop(quad.topDrops, isMaxX, isMaxZ);
			}
			
			// use custom side color logic for grass blocks
			if (quad.irisBlockMaterialId == EDhApiBlockMaterial.GRASS.index)
			{
				// only use dirt colors if debug rendering is disabled
				if (this.debugRenderingMode == EDhApiDebugRendering.OFF)
				{
					// determine if any custom coloring logic should be used
					if (this.grassSideRenderingMode != EDhApiGrassSideRendering.AS_GRASS)
					{
						// only change the vertex color if it's on the side or bottom
						if (quad.direction.axis.isHorizontal() || quad.direction == EDhDirection.DOWN)
						{
							if (this.grassSideRenderingMode == EDhApiGrassSideRendering.AS_DIRT
								// if we want the color to fade, only apply the dirt color to the bottom vertices
								|| ((this.grassSideRenderingMode == EDhApiGrassSideRendering.FADE_TO_DIRT
									|| this.grassSideRenderingMode == EDhApiGrassSideRendering.GRASS_TOP_BLOCK)
									&& quadBase[i][1] == 0)
								// always render the bottom as dirt
								|| quad.direction == EDhDirection.DOWN)
							{
								// for horizontal and bottom faces of grass blocks, use the  dirt color to
								// prevent green cliff walls
								color = this.clientLevelWrapper.getDirtBlockColor();
								color = ColorUtil.applyShade(color, this.getShade(quad.direction));
							}
						}
					}
				}
			}
			
			if (this.vertexFormat == EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META)
			{
				if (quadBase[i][1] == 0)
				{
					bottomColor = color;
				}
				else
				{
					topColor = color;
				}
				cornerDrops |= (drop * CORNER_UNITS_PER_DROP) << (i * Byte.SIZE);
				continue;
			}
			
			// block Y of this vertex
			short vertexY = (short) (quad.blockY + dy);
			byte subY = 0;
			// lower fluid corners
			if (drop != 0 
				&& this.vertexFormat == EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET)
			{
				vertexY--;
				subY = (byte) ((16 - drop) * 16);
			}
			
			byte uvFlag = BOX_FACE_UV_FLAG;
			byte u = 0;
			byte v = 0;
			if (quad.usesModelUv)
			{
				uvFlag = VERTEX_UV_FLAG;
				// same orientation as the shader's box face uvs
				if (quad.direction == EDhDirection.NORTH || quad.direction == EDhDirection.EAST)
				{
					u = (byte) ((quadBase[i][0] == 1) ? 0 : 255);
				}
				else
				{
					u = (byte) ((quadBase[i][0] == 1) ? 255 : 0);
				}
				v = (byte) ((dy > 0) ? 0 : 255);
			}
			
			// these formats store block positions,
			// the detail levels are capped to prevent overflowing
			this.putVertex(bb, (short) ((quad.colX + dx) * this.columnBlockWidth), vertexY, (short) ((quad.colZ + dz) * this.columnBlockWidth),
					quad.hasError ? ColorUtil.RED : color,
					quad.hasError ? 0 : normalIndex,
					quad.hasError ? 0 : quad.irisBlockMaterialId,
					quad.hasError ? 15 : quad.skyLight,
					quad.hasError ? 15 : quad.blockLight,
					quad.hasError ? 0 : quad.textureTileId,
					mx, my, mz,
					(byte) 0, subY, (byte) 0,
					uvFlag, u, v, (short) 0);
		}

		if (this.vertexFormat == EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META)
		{
			this.putBoxRecord(bb, quad, topColor, bottomColor, cornerDrops);
		}
	}
	
	/** The shader stretches the model to its column's width and its height. */
	private void putModelRecord(ByteBuffer bb, BufferQuad quad)
	{
		int directionAndFlags = quad.direction.faceIndex | RECORD_MODEL_FLAG;
		int plantOffset = (quad.modelOffsetX256 & RECORD_PLANT_OFFSET_MASK)
			| ((quad.modelOffsetY256 & RECORD_PLANT_OFFSET_MASK) << RECORD_PLANT_OFFSET_Y_SHIFT)
			| ((quad.modelOffsetZ256 & RECORD_PLANT_OFFSET_MASK) << RECORD_PLANT_OFFSET_Z_SHIFT);
		// the water surface at the block's corners
		int cornerDrops = (FluidSurfaceUtil.getCornerDrop(quad.topDrops, false, false) * CORNER_UNITS_PER_DROP)
			| ((FluidSurfaceUtil.getCornerDrop(quad.topDrops, true, false) * CORNER_UNITS_PER_DROP) << Byte.SIZE)
			| ((FluidSurfaceUtil.getCornerDrop(quad.topDrops, false, true) * CORNER_UNITS_PER_DROP) << (Byte.SIZE * 2))
			| ((FluidSurfaceUtil.getCornerDrop(quad.topDrops, true, true) * CORNER_UNITS_PER_DROP) << (Byte.SIZE * 3));
		
		bb.putInt((quad.colX & 0xFFFF) | (quad.blockY << 16));
		bb.putInt((quad.colZ & 0xFFFF) | (quad.textureTileId << 16));
		bb.putInt(DhModelQuadTable.INSTANCE.getOrAddIndex(quad.modelQuad));
		bb.putInt(this.toRgbaWord(quad.color));
		bb.putInt(plantOffset);
		bb.putInt(cornerDrops);
		bb.putInt((quad.blockId & RECORD_BLOCK_ID_MASK) | (quad.irisBlockMaterialId << RECORD_MATERIAL_SHIFT));
		bb.putInt(packRecordLight(quad.skyLight, quad.blockLight)
			| (directionAndFlags << RECORD_DIRECTION_AND_FLAGS_SHIFT)
			| (this.detailLevel << RECORD_DETAIL_LEVEL_SHIFT)
			| ((quad.widthNorthSouthOrHeight - 1) << RECORD_MODEL_HEIGHT_SHIFT));
	}
	/** Stretches the model to its column's width and its height. */
	private void putModelQuad(ByteBuffer bb, BufferQuad quad)
	{
		int[] corners = quad.modelQuad.cornerPositions;
		byte[] uvs = quad.modelQuad.cornerUvBytes;
		int unitsPerBlock = DhBlockModelQuad.CORNER_UNITS_PER_BLOCK;
		int unitsPerColumn = unitsPerBlock * this.columnBlockWidth;
		int minBlockX = quad.colX * this.columnBlockWidth;
		int minBlockZ = quad.colZ * this.columnBlockWidth;
		int height = quad.widthNorthSouthOrHeight;
		
		for (int i = 0; i < 4; i++)
		{
			// how far into its space this corner is, in 256ths of a block
			int x256 = (corners[i * 3] + quad.modelOffsetX256) * this.columnBlockWidth;
			int y256 = (corners[i * 3 + 1] + quad.modelOffsetY256) * height;
			int z256 = (corners[i * 3 + 2] + quad.modelOffsetZ256) * this.columnBlockWidth;
			
			// nothing sticks out above lowered water
			if (quad.topDrops != 0)
			{
				float drop = FluidSurfaceUtil.getDropAt(quad.topDrops, (float) x256 / unitsPerColumn, (float) z256 / unitsPerColumn);
				y256 = Math.min(y256, Math.round((height - drop) * unitsPerBlock));
			}
			
			this.putVertex(bb,
				(short) (minBlockX + Math.floorDiv(x256, unitsPerBlock)), (short) (quad.blockY + Math.floorDiv(y256, unitsPerBlock)), (short) (minBlockZ + Math.floorDiv(z256, unitsPerBlock)),
				quad.color, (byte) quad.direction.faceIndex,
				quad.irisBlockMaterialId, quad.skyLight, quad.blockLight,
				quad.textureTileId,
				0, 0, 0,
				(byte) Math.floorMod(x256, unitsPerBlock), (byte) Math.floorMod(y256, unitsPerBlock), (byte) Math.floorMod(z256, unitsPerBlock),
				VERTEX_UV_FLAG, uvs[i * 2], uvs[i * 2 + 1],
				quad.modelQuad.packedNormal);
		}
	}
	
	private void putBoxRecord(ByteBuffer bb, BufferQuad quad, int topColor, int bottomColor, int cornerDrops)
	{
		int light = quad.hasError ? packRecordLight(LodUtil.MAX_MC_LIGHT, LodUtil.MAX_MC_LIGHT) : packRecordLight(quad.skyLight, quad.blockLight);
		int directionAndFlags = quad.direction.faceIndex | (quad.usesModelUv ? RECORD_MODEL_UV_FLAG : 0);
		
		bb.putInt((quad.colX & 0xFFFF) | (quad.blockY << 16));
		bb.putInt((quad.colZ & 0xFFFF) | ((quad.hasError ? 0 : quad.textureTileId) << 16));
		bb.putInt((quad.widthEastWest & 0xFFFF) | (quad.widthNorthSouthOrHeight << 16));
		bb.putInt(this.toRgbaWord(quad.hasError ? ColorUtil.RED : topColor));
		bb.putInt(this.toRgbaWord(quad.hasError ? ColorUtil.RED : bottomColor));
		bb.putInt(cornerDrops);
		bb.putInt((quad.blockId & RECORD_BLOCK_ID_MASK) | ((quad.hasError ? 0 : quad.irisBlockMaterialId) << RECORD_MATERIAL_SHIFT));
		bb.putInt(light | (directionAndFlags << RECORD_DIRECTION_AND_FLAGS_SHIFT) | (this.detailLevel << RECORD_DETAIL_LEVEL_SHIFT));
	}
	private static int packRecordLight(byte skyLight, byte blockLight) { return (skyLight % 16) | ((blockLight % 16) << 4); }
	/** RGBA byte order */
	private int toRgbaWord(int color)
	{
		int alpha = this.doTransparency ? ColorUtil.getAlpha(color) : 255;
		return ColorUtil.getRed(color) | (ColorUtil.getGreen(color) << 8) | (ColorUtil.getBlue(color) << 16) | (alpha << 24);
	}
	
	private void putVertex(
		ByteBuffer bb, 
		short x, short y, short z, 
		int color, 
		byte normalIndex, byte irisBlockMaterialId, 
		byte skylight, byte blocklight,
		short textureTileId, 
		int mx, int my, int mz,
		byte subX, byte subY, byte subZ,
		byte flags, byte u, byte v, short normal)
	{
		bb.putShort(x);
		bb.putShort(y);
		bb.putShort(z);
		
		short meta = 0;
		{
			skylight %= 16;
			blocklight %= 16;
			meta |= (short) (skylight | (blocklight << 4));
			
			byte mircoOffset = 0;
			// mirco offset which is a xyz 2bit value
			// 0b00 = no offset
			// 0b01 = positive offset
			// 0b11 = negative offset
			// format is: 0b00zzyyxx
			if (mx != 0) { mircoOffset |= (byte) (mx > 0 ? 0b01 : 0b11); }
			if (my != 0) { mircoOffset |= (byte) (my > 0 ? 0b0100 : 0b1100); }
			if (mz != 0) { mircoOffset |= (byte) (mz > 0 ? 0b010000 : 0b110000); }
			meta |= (short) (mircoOffset << 8);
		}
		bb.putShort(meta);
		
		byte r = (byte) ColorUtil.getRed(color);
		byte g = (byte) ColorUtil.getGreen(color);
		byte b = (byte) ColorUtil.getBlue(color);
		byte a = this.doTransparency ? (byte) ColorUtil.getAlpha(color) : (byte) 255;
		bb.put(r);
		bb.put(g);
		bb.put(b);
		bb.put(a);
		
		// Block ID and normal index are used by the Iris format
		bb.put(irisBlockMaterialId);
		bb.put(normalIndex);
		
		// These two bytes were originally padding to keep the vertex a multiple of 4
		// and are treated as padding by Iris's mirror of this format, 
		// so the tile id is invisible to shader packs.
		bb.putShort(textureTileId);
		
		if (this.vertexFormat == EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET)
		{
			bb.put(subX);
			bb.put(subY);
			bb.put(subZ);
			bb.put(flags);
			bb.put(u);
			bb.put(v);
			bb.putShort(normal);
		}
	}
	
	//endregion buffer setup
	
	
	
	//=========//
	// getters //
	//=========//
	//region getters
	
	public EDhApiTerrainVertexFormat getVertexFormat() { return this.vertexFormat; }
	
	/** the LOD column detail level of the quads being built */
	public byte getDetailLevel() { return this.detailLevel; }
	/** how many blocks wide a column is */
	public int getColumnBlockWidth() { return this.columnBlockWidth; }
	
	/**
	 * @return the lowest detail (highest numerical) LOD column detail level the given vertex format can render.
	 * @see LodQuadBuilder#MAX_BLOCK_POSITION_SHORT_DETAIL_LEVEL
	 */
	public static byte getLowestRenderableDetailLevel(EDhApiTerrainVertexFormat vertexFormat)
	{
		if (vertexFormat == EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META)
		{
			// positions are in column units and the shader multiplies them by the column width
			return Byte.MAX_VALUE;
		}
		return MAX_BLOCK_POSITION_SHORT_DETAIL_LEVEL;
	}
	
	public boolean doesTransparency() { return this.doTransparency; }
	public float getShade(EDhDirection direction) { return this.shadeByFaceIndex[direction.faceIndex]; }
	
	/** True if grass sides can draw their top block texture */
	public boolean drawsGrassTopBlock()
	{
		return this.grassSideRenderingMode == EDhApiGrassSideRendering.GRASS_TOP_BLOCK
			&& this.debugRenderingMode == EDhApiDebugRendering.OFF
			&& this.vertexFormat != EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE;
	}
	
	public int getCurrentOpaqueQuadsCount()
	{
		int i = 0;
		for (ArrayList<BufferQuad> quadList : this.opaqueQuads)
		{
			i += quadList.size();
		}
		
		return i;
	}
	public int getCurrentTransparentQuadsCount()
	{
		if (!this.doTransparency)
		{
			return 0;
		}
		
		int i = 0;
		for (ArrayList<BufferQuad> quadList : this.transparentQuads)
		{
			i += quadList.size();
		}
		
		return i;
	}
	
	private static int maxBufferByteSize = -1;
	/** 
	 * The max number of bytes we allow for a single Vertex buffer.
	 * If an LOD has more data than this it will be split
	 * up into multiple buffers.
	 */
	public static int getMaxBufferByteSize()
	{
		if (maxBufferByteSize != -1)
		{
			return maxBufferByteSize;
		}
		
		// 2 MB
		// note: this is relatively small (10 MB was the previous max) to reduce stuttering
		// during the upload process by having smaller upload steps
		int maxVboByteSize = 2 * 1024 * 1024; 
		
		int maxQuadsPerBuffer = maxVboByteSize / BYTES_PER_QUAD;
		// integer truncation to remove decimal component
		int fullSizedBuffer = maxQuadsPerBuffer * BYTES_PER_QUAD;
		
		maxBufferByteSize = fullSizedBuffer;
		
		return fullSizedBuffer;
	}
	
	//endregion getters
	
	
	
	//=====================//
	// buffer quad pooling //
	//=====================//
	//region buffer quad pooling
	
	private BufferQuad getOrCreateBufferQuad()
	{
		// start from the back of the list so we don't have
		// to move the array around
		int index = this.bufferQuadCacheList.size() - 1;
		if (index < 0)
		{
			// cache empty, create a new object
			return new BufferQuad();
		}
		
		BufferQuad quad = this.bufferQuadCacheList.remove(index);
		if (quad != null) // shouldn't happen, but just in case
		{
			return quad;
		}
		
		return new BufferQuad();
	}
	
	private static void returnQuadsToCache(ArrayList<BufferQuad> quadCache, ArrayList<BufferQuad>[] quadsToReturn)
	{
		for (int i = 0; i < quadsToReturn.length; i++)
		{
			returnQuadsToCache(quadCache, quadsToReturn[i]);
		}
	}
	private static void returnQuadsToCache(ArrayList<BufferQuad> quadCache, ArrayList<BufferQuad> quadsToReturn)
	{
		// manual add and loop to reduce GC pressure due to addAll() doing unnecessary
		// array copies
		for (int i = 0; i < quadsToReturn.size(); i++)
		{
			quadCache.add(quadsToReturn.get(i));
		}
		
		quadsToReturn.clear();
	}
	
	//endregion buffer quad pooling
	
	
	
	//================//
	// base overrides //
	//================//
	//region base overrides
	
	// can be used/closed multiple times
	@Override 
	public void close()
	{
		returnQuadsToCache(this.bufferQuadCacheList, this.opaqueQuads);
		returnQuadsToCache(this.bufferQuadCacheList, this.transparentQuads);
		returnQuadsToCache(this.bufferQuadCacheList, this.opaqueModelQuads);
		returnQuadsToCache(this.bufferQuadCacheList, this.transparentModelQuads);
		returnQuadsToCache(this.bufferQuadCacheList, this.modelQuadsWithoutSsao);
	}
	
	//endregion base overrides
	
	
	
}
