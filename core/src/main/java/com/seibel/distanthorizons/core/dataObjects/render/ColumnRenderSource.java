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

package com.seibel.distanthorizons.core.dataObjects.render;

import com.seibel.distanthorizons.api.enums.config.EDhApiVerticalQuality;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.core.dataObjects.render.textures.BlockRenderRegistry;
import com.seibel.distanthorizons.core.enums.EDhDirection;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import com.seibel.distanthorizons.core.sql.dto.util.FullDataMinMaxPosUtil;
import com.seibel.distanthorizons.core.util.RenderDataPointReducingList;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.AbstractPhantomArrayList;
import com.seibel.distanthorizons.core.util.objects.pooling.PhantomArrayList.PhantomArrayListPool;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.dataObjects.render.columnViews.ColumnRenderView;
import com.seibel.distanthorizons.core.util.RenderDataPointUtil;
import com.seibel.distanthorizons.core.util.RenderDataPointAttributeUtil;
import com.seibel.distanthorizons.core.config.Config;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import com.seibel.distanthorizons.core.logging.DhLogger;
import org.jetbrains.annotations.Nullable;

/**
 * Stores the render data used to generate OpenGL buffers.
 *
 * @see RenderDataPointUtil
 */
public class ColumnRenderSource extends AbstractPhantomArrayList
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();
	
	/** measured in data columns */
	public static final int WIDTH = 64;
	
	public static final PhantomArrayListPool ARRAY_LIST_POOL = new PhantomArrayListPool("Render Source");
	
	
	
	/** 
	 * will be zero if an empty data source was created 
	 * @see EDhApiVerticalQuality#calculateMaxNumberOfVerticalSlicesAtDetailLevel(byte) 
	 */
	public int maxVerticalSliceCount;
	public long pos;
	public int yOffset;
	
	/** the columns this source holds, min is inclusive, max is exclusive */
	public final int minX;
	public final int maxX;
	public final int minZ;
	public final int maxZ;
	
	public final LongArrayList renderDataContainer;
	/**
	 * void data is a 2D array
	 * that represents the air render data below
	 * LODs that aren't right up against the minimum world height.
	 * <br><br>
	 * This is necessary so sky/block lighting is correct.
	 * Otherwise those air LODs will be optimized away by
	 * the {@link RenderDataPointReducingList}.
	 */
	public final LongArrayList voidRenderDataContainer;
	
	/** set and fluid data for each data point, see {@link RenderDataPointAttributeUtil} */
	private final ByteArrayList attributeContainer;
	/** 1 for columns that don't draw block models */
	private final ByteArrayList modelsDisabledByColumn;
	/**
	 * Palette index -> block ID and {@link BlockRenderRegistry} set id. <br>
	 * Index 0 is always the flat set with block ID 0.
	 */
	private final LongArrayList palette = new LongArrayList();
	/** palette entry -> palette index */
	private final Long2IntOpenHashMap paletteIndexByEntry = new Long2IntOpenHashMap();
	private final boolean storesSetIds;
	private final boolean usesTextures;
	
	private boolean isEmpty = true;
	
	
	
	//==============//
	// constructors //
	//==============//
	//region
	
	public static ColumnRenderSource createEmpty(long pos, int maxVertSliceCount, int yOffset, AbstractDhApiRenderDefinition renderDefinition, @Nullable EDhDirection adjDirection)
	{ return new ColumnRenderSource(pos, maxVertSliceCount, yOffset, renderDefinition, adjDirection); }
	/**
	 * Creates an empty ColumnRenderSource.
	 *
	 * @param pos the relative position of the container
	 * @param maxVertSliceCount the maximum vertical size of the container
	 * @param adjDirection if not null only the edge row on this side is stored
	 */
	private ColumnRenderSource(long pos, int maxVertSliceCount, int yOffset, AbstractDhApiRenderDefinition renderDefinition, @Nullable EDhDirection adjDirection)
	{
		super(ARRAY_LIST_POOL, 2, 0, 2, 0, 0);
		
		this.pos = pos;
		this.yOffset = yOffset;
		
		this.maxVerticalSliceCount = maxVertSliceCount;
		
		if (adjDirection == null)
		{
			// the full data source is populated
			this.minX = 0;
			this.maxX = WIDTH;
			this.minZ = 0;
			this.maxZ = WIDTH;
		}
		else
		{
			// only part of the data source will be populated/needed
			long encodedMinMaxPos = FullDataMinMaxPosUtil.getEncodedMinMaxPos(adjDirection);
			this.minX = FullDataMinMaxPosUtil.getAdjMinX(encodedMinMaxPos);
			this.maxX = FullDataMinMaxPosUtil.getAdjMaxX(encodedMinMaxPos);
			this.minZ = FullDataMinMaxPosUtil.getAdjMinZ(encodedMinMaxPos);
			this.maxZ = FullDataMinMaxPosUtil.getAdjMaxZ(encodedMinMaxPos);
		}
		
		int columnCount = (this.maxX - this.minX) * (this.maxZ - this.minZ);
		int maxDatapointCount = columnCount * this.maxVerticalSliceCount;
		this.renderDataContainer = this.pooledArraysCheckout.getLongArray(0, maxDatapointCount);
		this.voidRenderDataContainer = this.pooledArraysCheckout.getLongArray(1, columnCount);
		
		// set ids are only stored for high detail sections that use textures or block models
		this.usesTextures = texturedLodsEnabledAtDetailLevel(this.getDataDetailLevel());
		this.storesSetIds = this.usesTextures
			|| BlockRenderRegistry.modelsDrawnAtDetailLevel(this.getDataDetailLevel(), renderDefinition);
		this.palette.add(BlockRenderRegistry.FLAT_SET_ID);
		this.paletteIndexByEntry.put(BlockRenderRegistry.FLAT_SET_ID, 0);
		
		this.attributeContainer = this.pooledArraysCheckout.getByteArray(0, maxDatapointCount * RenderDataPointAttributeUtil.RECORD_SIZE_IN_BYTES);
		this.modelsDisabledByColumn = this.pooledArraysCheckout.getByteArray(1, columnCount);
	}
	private static boolean texturedLodsEnabledAtDetailLevel(byte dataDetailLevel)
	{
		return Config.Client.Advanced.Graphics.Texture.enableTexturedLods.get()
			&& dataDetailLevel <= Config.Client.Advanced.Graphics.Texture.maxTexturedLodDetailLevel.get();
	}
	
	//endregion
	
	
	
	//========================//
	// datapoint manipulation //
	//========================//
	//region
	
	public long getDataPoint(int posX, int posZ, int verticalIndex) 
	{ return this.renderDataContainer.getLong(this.getDatapointIndex(posX, posZ, verticalIndex)); }
	
	public void populateColumnView(ColumnRenderView view, int posX, int posZ) throws IllegalArgumentException
	{
		int dataOffset = this.getDatapointIndex(posX, posZ, 0);
		int voidDataOffset = this.getColumnIndex(posX, posZ);
		
		// don't allow returning views that are outside this render source's bounds
		if (posX < this.minX || posX >= this.maxX
			|| posZ < this.minZ || posZ >= this.maxZ)
		{
			throw new IllegalArgumentException("Column View pos outside valid range ["+posX+","+posZ+"].");
		}
		else if (dataOffset >= this.renderDataContainer.size())
		{
			throw new IllegalArgumentException("Column Data View offset ["+dataOffset+"] greater than parent render data container ["+DhSectionPos.toString(this.pos)+"] size ["+this.renderDataContainer.size()+"].");
		}
		else if (voidDataOffset >= this.voidRenderDataContainer.size())
		{
			throw new IllegalArgumentException("Column Void View offset ["+voidDataOffset+"] greater than parent render data container ["+DhSectionPos.toString(this.pos)+"] size ["+this.voidRenderDataContainer.size()+"].");
		}
		
		view.populate(
			this.renderDataContainer, this.voidRenderDataContainer, 
			this.maxVerticalSliceCount,
			dataOffset, voidDataOffset, 
			this.maxVerticalSliceCount);
	}
	
	//endregion
	
	
	
	//====================//
	// attribute handling //
	//====================//
	//region
	
	private int getAttributeOffset(int posX, int posZ, int verticalIndex) { return this.getDatapointIndex(posX, posZ, verticalIndex) * RenderDataPointAttributeUtil.RECORD_SIZE_IN_BYTES; }
	
	public boolean hasSetIds() { return this.storesSetIds; }
	public boolean usesTextures() { return this.usesTextures; }
	
	public void disableModelsInColumn(int posX, int posZ) { this.modelsDisabledByColumn.set(this.getColumnIndex(posX, posZ), (byte) 1); }
	public boolean columnDrawsModels(int posX, int posZ) { return this.modelsDisabledByColumn.getByte(this.getColumnIndex(posX, posZ)) == 0; }
	
	public int getPaletteSize() { return this.palette.size(); }
	public int getPaletteSetId(int paletteIndex) { return (int) (this.palette.getLong(paletteIndex) & 0xFFFF); }
	/** the palette can grow while a build is running */
	public int getPaletteBlockId(int paletteIndex) { return (paletteIndex < this.palette.size()) ? (int) (this.palette.getLong(paletteIndex) >> 16) : 0; }

	/** Sets the set id, block ID and fluid data for the given data point */
	public void setDataPointAttributes(int posX, int posZ, int verticalIndex, short setId, int blockId, int fluidAmount, boolean waterlogged)
	{
		int paletteIndex = this.getOrAddPaletteIndex(setId, blockId);
		RenderDataPointAttributeUtil.setRecord(this.attributeContainer, this.getAttributeOffset(posX, posZ, verticalIndex), paletteIndex, fluidAmount, waterlogged);
	}
	
	public int getDataPointPaletteIndex(int posX, int posZ, int verticalIndex)
	{ return RenderDataPointAttributeUtil.getSetPaletteIndex(this.attributeContainer, this.getAttributeOffset(posX, posZ, verticalIndex)); }
	
	public int getDataPointFluidAmount(int posX, int posZ, int verticalIndex)
	{ return RenderDataPointAttributeUtil.getFluidAmount(this.attributeContainer, this.getAttributeOffset(posX, posZ, verticalIndex)); }
	
	public boolean isDataPointWaterlogged(int posX, int posZ, int verticalIndex)
	{ return RenderDataPointAttributeUtil.isWaterlogged(this.attributeContainer, this.getAttributeOffset(posX, posZ, verticalIndex)); }
	
	private int getOrAddPaletteIndex(short setId, int blockId)
	{
		// 65,536 set and block ID pairs fit in 2 byte indices
		long paletteEntry = ((long) blockId << 16) | (setId & 0xFFFF);
		int paletteIndex = this.paletteIndexByEntry.getOrDefault(paletteEntry, -1);
		if (paletteIndex == -1)
		{
			paletteIndex = this.palette.size();
			this.palette.add(paletteEntry);
			this.paletteIndexByEntry.put(paletteEntry, paletteIndex);
		}
		return paletteIndex;
	}
	
	//endregion
	
	
	
	//=====================//
	// data helper methods //
	//=====================//
	//region
	
	public byte getDataDetailLevel() { return (byte) (DhSectionPos.getDetailLevel(this.pos) - DhSectionPos.SECTION_MINIMUM_DETAIL_LEVEL); }
	
	public boolean isEmpty() { return this.isEmpty; }
	public void markNotEmpty() { this.isEmpty = false; }
	
	/** can be used when debugging */
	public boolean hasNonVoidDataPoints()
	{
		if (this.isEmpty)
		{
			return false;
		}
		
		try (ColumnRenderView columnView = ColumnRenderView.getPooled())
		{
			for (int x = this.minX; x < this.maxX; x++)
			{
				for (int z = this.minZ; z < this.maxZ; z++)
				{
					this.populateColumnView(columnView, x, z);
					for (int i = 0; i < columnView.size; i++)
					{
						long dataPoint = columnView.get(i);
						if (!RenderDataPointUtil.hasZeroHeight(dataPoint))
						{
							return true;
						}
					}
				}
			}
		}
		
		return false;
	}
	
	private int getDatapointIndex(int posX, int posZ, int verticalIndex)
	{
		return (this.getColumnIndex(posX, posZ) * this.maxVerticalSliceCount)
			+ verticalIndex;
	}
	
	private int getColumnIndex(int posX, int posZ)
	{
		return ((posX - this.minX) * (this.maxZ - this.minZ))
			+ (posZ - this.minZ);
	}
	
	//endregion
	
	
	
	//==============//
	// base methods //
	//==============//
	//region
	
	@Override
	public String toString()
	{
		String LINE_DELIMITER = "\n";
		String DATA_DELIMITER = " ";
		String SUBDATA_DELIMITER = ",";
		StringBuilder stringBuilder = new StringBuilder();
		
		stringBuilder.append(DhSectionPos.toString(this.pos));
		stringBuilder.append(LINE_DELIMITER);
		
		int size = 1;
		for (int z = 0; z < size; z++)
		{
			for (int x = 0; x < size; x++)
			{
				for (int y = 0; y < this.maxVerticalSliceCount; y++)
				{
					//Converting the dataToHex
					stringBuilder.append(Long.toHexString(this.getDataPoint(this.minX + x, this.minZ + z, y)));
					if (y != this.maxVerticalSliceCount - 1)
						stringBuilder.append(SUBDATA_DELIMITER);
				}
				
				if (x != size - 1)
					stringBuilder.append(DATA_DELIMITER);
			}
			
			if (z != size - 1)
				stringBuilder.append(LINE_DELIMITER);
		}
		return stringBuilder.toString();
	}
	
	//endregion
	
	
	
}
