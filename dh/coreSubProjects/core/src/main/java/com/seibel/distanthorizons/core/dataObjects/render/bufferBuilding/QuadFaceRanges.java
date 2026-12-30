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
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;

/**
 * Where each direction's quads are in a buffer of quad records.
 * The quads are sorted by direction (see {@link LodQuadBuilder}), so the ones
 * that can only be seen from behind can be left out of the draw call.
 */
public final class QuadFaceRanges
{
	private static final int RECORD_BYTE_SIZE = EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META.bytesPerVertex * 4;
	private static final int DIRECTION_COUNT = 6;
	/** same order as {@link com.seibel.distanthorizons.core.enums.EDhDirection} */
	private static final int DOWN = 0;
	private static final int UP = 1;
	private static final int NORTH = 2;
	private static final int SOUTH = 3;
	private static final int WEST = 4;
	
	/** the first quad of each direction, then of the models (which are always drawn), then the quad count */
	private final int[] starts;
	/** in blocks above the level's lowest */
	private final int highestDownY;
	private final int lowestUpY;
	
	private QuadFaceRanges(int[] starts, int highestDownY, int lowestUpY)
	{
		this.starts = starts;
		this.highestDownY = highestDownY;
		this.lowestUpY = lowestUpY;
	}
	
	/** @return null if the buffer doesn't contain sorted quad records */
	@Nullable
	public static QuadFaceRanges of(ByteBuffer buffer, int bytesPerVertex)
	{
		if (bytesPerVertex * 4 != RECORD_BYTE_SIZE)
		{
			return null;
		}
		
		int quadCount = (buffer.limit() - buffer.position()) / RECORD_BYTE_SIZE;
		int[] starts = new int[DIRECTION_COUNT + 2];
		int highestDownY = Integer.MIN_VALUE;
		int lowestUpY = Integer.MAX_VALUE;
		int lastGroup = 0;
		for (int i = 0; i < quadCount; i++)
		{
			int recordPosition = buffer.position() + (i * RECORD_BYTE_SIZE);
			int directionAndFlags = (buffer.getInt(recordPosition + RECORD_BYTE_SIZE - Integer.BYTES) >>> LodQuadBuilder.RECORD_DIRECTION_AND_FLAGS_SHIFT) & 0xFF;
			int group = ((directionAndFlags & LodQuadBuilder.RECORD_MODEL_FLAG) != 0) ? DIRECTION_COUNT : (directionAndFlags & 0b111);
			if (group < lastGroup)
			{
				return null;
			}
			while (lastGroup < group)
			{
				lastGroup++;
				starts[lastGroup] = i;
			}
			
			int y = buffer.getInt(recordPosition) >>> 16;
			if (group == DOWN)
			{
				highestDownY = Math.max(highestDownY, y);
			}
			else if (group == UP)
			{
				lowestUpY = Math.min(lowestUpY, y);
			}
		}
		while (lastGroup < DIRECTION_COUNT + 1)
		{
			lastGroup++;
			starts[lastGroup] = quadCount;
		}
		return new QuadFaceRanges(starts, highestDownY, lowestUpY);
	}
	
	/**
	 * @param x the section's lowest corner relative to the camera, same for y and z
	 * @param ranges is filled with the first quad and quad count of each range to draw, up to 4 of them
	 * @return how many ranges to draw
	 */
	public int getVisibleRanges(float x, float y, float z, int blockWidth, int[] ranges)
	{
		int rangeCount = 0;
		for (int group = 0; group <= DIRECTION_COUNT; group++)
		{
			int start = this.starts[group];
			int count = this.starts[group + 1] - start;
			// 1 block of tolerance for lowered water and the like
			boolean visible =
				(group == DOWN) ? (y + this.highestDownY > -1)
				: (group == UP) ? (y + this.lowestUpY < 1)
				: (group == NORTH) ? (z + blockWidth > -1)
				: (group == SOUTH) ? (z < 1)
				: (group == WEST) ? (x + blockWidth > -1)
				: (group == DIRECTION_COUNT) || (x < 1);
			if (count == 0 || !visible)
			{
				continue;
			}
			
			if (rangeCount > 0 
				&& ranges[(rangeCount * 2) - 2] + ranges[(rangeCount * 2) - 1] == start)
			{
				ranges[(rangeCount * 2) - 1] += count;
			}
			else
			{
				ranges[rangeCount * 2] = start;
				ranges[(rangeCount * 2) + 1] = count;
				rangeCount++;
			}
		}
		return rangeCount;
	}
	
}
