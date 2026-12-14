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

package com.seibel.distanthorizons.common.render.blaze.wrappers.buffer;

#if MC_VER <= MC_1_21_10
public class BlazeModelQuadTable {}

#else

#if MC_VER <= MC_26_2_0
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
#else
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
#endif

import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiModelTable;
import com.seibel.distanthorizons.core.dataObjects.render.textures.DhModelQuadTable;

import java.nio.ByteBuffer;

/** The model quad table as a texel buffer */
public class BlazeModelQuadTable implements IDhApiModelTable
{
	public static final BlazeModelQuadTable INSTANCE = new BlazeModelQuadTable();
	
	private static final GpuDevice GPU_DEVICE = RenderSystem.getDevice();
	private static final CommandEncoder COMMAND_ENCODER = GPU_DEVICE.createCommandEncoder();
	
	private static final int BYTES_PER_ENTRY = DhModelQuadTable.WORDS_PER_ENTRY * Integer.BYTES;
	
	
	private GpuBuffer gpuBuffer = null;
	public GpuBuffer getGpuBuffer() { return this.gpuBuffer; }
	
	
	
	//==============//
	// constructors //
	//==============//
	//region constructors
	
	private BlazeModelQuadTable() { }
	
	//endregion constructors
	
	
	
	@Override
	public void tryCreateOrResize(int entryCount)
	{
		if (this.gpuBuffer != null)
		{
			this.gpuBuffer.close();
		}
		
		int usage = GpuBuffer.USAGE_COPY_DST
			| GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER;
		this.gpuBuffer = GPU_DEVICE.createBuffer(BlazeModelQuadTable::getName, usage, entryCount * BYTES_PER_ENTRY);
	}
	private static String getName() { return "distantHorizons:ModelQuadTable"; }
	
	@Override
	public void writeEntries(ByteBuffer entryBuffer, int firstEntryIndex, int entryCount)
	{
		GpuBufferSlice bufferSlice = new GpuBufferSlice(this.gpuBuffer, 
			firstEntryIndex * BYTES_PER_ENTRY, entryCount * BYTES_PER_ENTRY);
		COMMAND_ENCODER.writeToBuffer(bufferSlice, entryBuffer);
	}
	
	
	
}
#endif
