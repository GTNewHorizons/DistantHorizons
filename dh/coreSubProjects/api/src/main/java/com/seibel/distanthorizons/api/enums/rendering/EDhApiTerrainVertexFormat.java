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

package com.seibel.distanthorizons.api.enums.rendering;

import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiModelTable;

/**
 * POS_META_COLOR_MATERIAL_NORMAL_TEXTURE,			<br>
 * POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET,	<br>
 * INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META,	<br><br>
 *
 * The layout of DH's terrain buffers.
 *
 * @since API 7.3.0
 * @version 2026-12-21
 */
public enum EDhApiTerrainVertexFormat
{
	/**
	 * 16 bytes per vertex, positions are whole blocks so fluids aren't lowered. <br>
	 * <code>
	 * ushort x, y, z <br>
	 * ushort meta (sky light, block light, micro offset) <br>
	 * ubyte r, g, b, a <br>
	 * ubyte material id <br>
	 * ubyte normal index <br>
	 * ushort texture tile id
	 * </code>
	 */
	POS_META_COLOR_MATERIAL_NORMAL_TEXTURE(16),
	
	/**
	 * 24 bytes per vertex, the same as {@link #POS_META_COLOR_MATERIAL_NORMAL_TEXTURE} followed by: <br>
	 * <code>
	 * ushort x, y, z <br>
	 * ushort meta (sky light, block light, micro offset) <br>
	 * ubyte r, g, b, a <br>
	 * ubyte material id <br>
	 * ubyte normal index <br>
	 * ushort texture tile id <br>
	 * ubyte sub-block offset xyz, and flags w <br>
	 * ubyte u, v <br>
	 * ushort normal
	 * </code>
	 * The offsets are in 256ths of a block and are added to the position (lowered fluid surfaces). <br>
	 * Model quads and box faces with model uvs set flag bit 0 and use u, v, other box faces leave the flags, u, v, and normal as 0. <br>
	 * Flat models less than 1/16 from a side also set flag bit 1, they're pulled toward the camera. <br>
	 * Flagged vertices read x, y, z as signed shorts since model corners can be below 0.
	 */
	POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET(24),
	
	/**
	 * 32 bytes per quad, stored in a 1024 texel wide 2D texture and read by vertex index.
	 * This is counted as 8 bytes per vertex since each quad draws 4 vertices. <br><br>
	 *
	 * This format contains two different record types: terrain quads and model quads.
	 * Bit 3 of the flags determines which type each record is. <br><br>
	 *
	 * Terrain quads (flag bit 3 is 0) are the faces of DH's LOD columns
	 * and can cover multiple blocks. <br>
	 * <code>
	 * ushort x, y, z <br>
	 * ushort texture tile id <br>
	 * ushort width, height <br>
	 * ubyte r, g, b, a of the top corners <br>
	 * ubyte r, g, b, a of the bottom corners <br>
	 * ubyte how far each corner is lowered, in 256ths of a block <br>
	 * 24 bit block id, ubyte material id <br>
	 * ubyte sky + block light, ubyte direction (bits 0-2) + flags, ubyte detail level, ubyte padding
	 * </code>
	 * Horizontal positions and widths (x, z, and the width/height along the X or Z axis)
	 * are in LOD columns, multiply them by <code>2^detail level</code> to get blocks.
	 * Vertical positions and heights (y, and the height of side faces) are in blocks.
	 * This allows very low detail LODs without overflowing the 16 bit fields. <br>
	 * Corners are lowered for fluid surfaces. <br>
	 * If flag bit 4 is set the texture is stretched across the quad using 0-1 uvs
	 * instead of repeating every block. <br><br>
	 *
	 * Model quads (flag bit 3 is 1) are a single face of a block model.
	 * They're only used at block detail (detail level 0), so their positions are in blocks.
	 * Each unique face's corner positions, uvs, and normal are stored once in the model table
	 * (see {@link IDhApiModelTable}) and referenced by index. <br>
	 * <code>
	 * ushort x, y, z <br>
	 * ushort texture tile id <br>
	 * uint model table index <br>
	 * ubyte r, g, b, a <br>
	 * 10 bit signed model offset x, y, z, in 256ths of a block <br>
	 * ubyte how far the water surface is lowered at each block corner, in 256ths of a block <br>
	 * 24 bit block id, ubyte material id <br>
	 * ubyte sky + block light, ubyte direction (bits 0-2) + flags, ushort padding
	 * </code>
	 * The model offset is added to every corner,
	 * and any corner above the water surface is lowered to it. <br>
	 * If flag bit 5 is set the model is flat and less than 1/16 of a block from a side,
	 * these quads are pulled toward the camera to prevent z-fighting. <br><br>
	 *
	 * {@link IDhApiRenderProxy#getTerrainDecodeShaderSource(EDhApiTerrainVertexFormat)} returns GLSL that reads
	 * both record types, so shaders don't need to parse the records themselves.
	 *
	 * @since API 7.4.0
	 */
	INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META(8);
	
	
	
	public final int bytesPerVertex;
	
	EDhApiTerrainVertexFormat(int bytesPerVertex) 
	{
		this.bytesPerVertex = bytesPerVertex;
		if (this.bytesPerVertex % 4 != 0)
		{
			// This is just for dev time validation
			throw new UnsupportedOperationException("Vertex Formats must be multiples of 4.");
		}
	}
	
	
	
}
