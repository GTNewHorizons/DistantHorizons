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

package com.seibel.distanthorizons.common.render.blaze;

#if MC_VER <= MC_1_21_10
public class BlazeDhCrosshairDepthReader {}

#else

#if MC_VER <= MC_26_2_0
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
#else
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import com.mojang.blaze3d.systems.RenderSystem;
#endif

import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingApi;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.common.render.blaze.wrappers.texture.BlazeTextureWrapper;
import com.seibel.distanthorizons.common.render.openGl.GlDhCrosshairDepthReader;
import com.seibel.distanthorizons.common.render.openGl.glObject.GlDhFramebuffer;
import com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper;
import com.seibel.distanthorizons.core.render.CameraZoom;
import com.seibel.distanthorizons.core.render.RenderParam;

/** Reads DH's depth under the crosshair while zoomed, without waiting on the GPU */
public class BlazeDhCrosshairDepthReader
{
	private static final GpuDevice GPU_DEVICE = RenderSystem.getDevice();
	private static final CommandEncoder COMMAND_ENCODER = GPU_DEVICE.createCommandEncoder();

	public static final BlazeDhCrosshairDepthReader INSTANCE = new BlazeDhCrosshairDepthReader();

	/** holds one depth value */
	private GpuBuffer depthBuffer;
	/** null when no copy is running */
	private GpuFence copyFence;
	#if MC_VER <= MC_26_3_0
	/** used on MC's OpenGL backend */
	private GlDhFramebuffer glDepthFramebuffer;
	#endif



	private BlazeDhCrosshairDepthReader() { }
	
	/** does nothing if a read is already in progress (doesn't block/stutter the frame) */
	public void tryRead(BlazeTextureWrapper depthTexture, DhApiRenderParam renderParams)
	{
		#if MC_VER <= MC_26_3_0
		// MC's OpenGL depth copy is broken before 26.4
		if (MinecraftRenderWrapper.INSTANCE.getMcRenderingApi() == EDhApiRenderingApi.OPEN_GL
			&& !depthTexture.isEmpty())
		{
			if (this.glDepthFramebuffer == null)
			{
				this.glDepthFramebuffer = new GlDhFramebuffer();
			}
			
			this.glDepthFramebuffer.addDepthAttachment(((GlTexture) depthTexture.getTexture()).glId(), false);
			GlDhCrosshairDepthReader.INSTANCE.tryRead(this.glDepthFramebuffer.getId(), depthTexture.getWidth(), depthTexture.getHeight(), renderParams);
			return;
		}
		#endif
		
		// the running copy finishes first
		if (this.copyFence != null)
		{
			// wait until the fence has finished
			if (!this.copyFence.awaitCompletion(0))
			{
				return;
			}

			this.copyFence.close();
			this.copyFence = null;

			#if MC_VER <= MC_26_1_2
			try (GpuBuffer.MappedView mappedView = COMMAND_ENCODER.mapBuffer(this.depthBuffer, true, false))
			#else
			try (GpuBufferSlice.MappedView mappedView = this.depthBuffer.map(true, false))
			#endif
			{
				CameraZoom.INSTANCE.setCrosshairTarget(mappedView.data().getFloat(0), (RenderParam) renderParams);
			}
		}
		
		// don't try reading the depth if we aren't zoomed (the depth isn't needed)
		if (CameraZoom.INSTANCE.magnification <= CameraZoom.NOT_ZOOMED_MAGNIFICATION
			|| depthTexture.isEmpty())
		{
			return;
		}

		if (this.depthBuffer == null)
		{
			int usage = GpuBuffer.USAGE_COPY_DST
				| GpuBuffer.USAGE_MAP_READ;
			this.depthBuffer = GPU_DEVICE.createBuffer(() -> "distantHorizons:CrosshairDepth", usage, Float.BYTES);
		}

		// read the one pixel in the center of the screen
		int centerX = depthTexture.getWidth() / 2;
		int centerY = depthTexture.getHeight() / 2;
		#if MC_VER <= MC_26_3_0
		COMMAND_ENCODER.copyTextureToBuffer(depthTexture.getTexture(), this.depthBuffer, 0, () -> {}, 0, centerX, centerY, 1, 1);
		#else
		COMMAND_ENCODER.copyTextureToBuffer(depthTexture.getTexture(), this.depthBuffer, 0, 0, centerX, centerY, 1, 1);
		#endif
		
		this.copyFence = COMMAND_ENCODER.createFence();
	}

}
#endif
