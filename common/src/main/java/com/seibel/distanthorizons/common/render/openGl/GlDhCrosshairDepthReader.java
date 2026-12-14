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

package com.seibel.distanthorizons.common.render.openGl;

import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftGLWrapper;
import com.seibel.distanthorizons.core.render.CameraZoom;
import com.seibel.distanthorizons.core.render.RenderParam;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static com.seibel.distanthorizons.lwjgl.LWJGLServiceProvider.LWJGL;

/** Reads DH's depth under the crosshair while zoomed, without waiting on the GPU */
public class GlDhCrosshairDepthReader
{
	private static final MinecraftGLWrapper GLMC = MinecraftGLWrapper.INSTANCE;
	
	public static final GlDhCrosshairDepthReader INSTANCE = new GlDhCrosshairDepthReader();
	
	/** pixel pack buffer holding one depth value */
	private int depthBufferId = 0;
	/** 0 when no read is running */
	private long readFence = 0;
	
	
	
	private GlDhCrosshairDepthReader() { }
	
	/** does nothing if a read is already in progress (doesn't block/stutter the frame) */
	public void tryRead(int framebufferId, int width, int height, DhApiRenderParam renderParams)
	{
		// the running read finishes first
		if (this.readFence != 0)
		{
			// wait until the fence has finished
			if (LWJGL.glClientWaitSync(this.readFence, 0, 0) == GL32.GL_TIMEOUT_EXPIRED)
			{
				return;
			}
			
			LWJGL.glDeleteSync(this.readFence);
			this.readFence = 0;
			
			LWJGL.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, this.depthBufferId);
			ByteBuffer depthData = LWJGL.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0, Float.BYTES, GL30.GL_MAP_READ_BIT);
			CameraZoom.INSTANCE.setCrosshairTarget(depthData.order(ByteOrder.nativeOrder()).getFloat(0), (RenderParam) renderParams);
			LWJGL.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
			LWJGL.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
		}
		
		// don't try reading the depth if we aren't zoomed (the depth isn't needed)
		if (CameraZoom.INSTANCE.magnification <= CameraZoom.NOT_ZOOMED_MAGNIFICATION)
		{
			return;
		}
		
		if (this.depthBufferId == 0)
		{
			this.depthBufferId = LWJGL.glGenBuffers();
			LWJGL.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, this.depthBufferId);
			LWJGL.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, Float.BYTES, GL15.GL_STREAM_READ);
		}
		
		// read the one pixel in the center of the screen
		GLMC.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebufferId);
		LWJGL.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, this.depthBufferId);
		LWJGL.glReadPixels(width / 2, height / 2, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, 0);
		LWJGL.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
		
		this.readFence = LWJGL.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
	}
	
}
