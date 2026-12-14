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

package com.seibel.distanthorizons.common.render.openGl.terrain;

import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiModelTable;
import com.seibel.distanthorizons.core.dataObjects.render.textures.DhModelQuadTable;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;

import static com.seibel.distanthorizons.lwjgl.LWJGLServiceProvider.LWJGL;

/** The model quad table as a texture buffer */
public class GlModelQuadTable implements IDhApiModelTable
{
	public static final GlModelQuadTable INSTANCE = new GlModelQuadTable();
	
	/** texture unit the table is bound to */
	public static final int GL_BOUND_INDEX = 5;
	
	private static final int BYTES_PER_ENTRY = DhModelQuadTable.WORDS_PER_ENTRY * Integer.BYTES;
	
	
	private int bufferId = 0;
	private int textureId = 0;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	private GlModelQuadTable() { }
	
	//endregion constructor
	
	
	
	//===============//
	// entry writing //
	//===============//
	//region entry writing
	
	@Override
	public void tryCreateOrResize(int entryCount)
	{
		if (this.bufferId != 0)
		{
			LWJGL.glDeleteBuffers(this.bufferId);
			LWJGL.glDeleteTextures(this.textureId);
		}
		
		this.bufferId = LWJGL.glGenBuffers();
		LWJGL.glBindBuffer(GL31.GL_TEXTURE_BUFFER, this.bufferId);
		LWJGL.glBufferData(GL31.GL_TEXTURE_BUFFER, (long) entryCount * BYTES_PER_ENTRY, GL15.GL_STATIC_DRAW);
		LWJGL.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
		
		this.textureId = LWJGL.glGenTextures();
		LWJGL.glBindTexture(GL31.GL_TEXTURE_BUFFER, this.textureId);
		LWJGL.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32UI, this.bufferId);
		LWJGL.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
	}
	
	@Override
	public void writeEntries(ByteBuffer entryBuffer, int firstEntryIndex, int entryCount)
	{
		LWJGL.glBindBuffer(GL31.GL_TEXTURE_BUFFER, this.bufferId);
		LWJGL.glBufferSubData(GL31.GL_TEXTURE_BUFFER, (long) firstEntryIndex * BYTES_PER_ENTRY, entryBuffer);
		LWJGL.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
	}
	
	//endregion entry writing
	
	
	
	//=========//
	// binding //
	//=========//
	//region binding
	
	public void bind()
	{
		LWJGL.glActiveTexture(GL13.GL_TEXTURE0 + GL_BOUND_INDEX);
		LWJGL.glBindTexture(GL31.GL_TEXTURE_BUFFER, this.textureId);
		LWJGL.glActiveTexture(GL13.GL_TEXTURE0);
	}
	
	public void unbind()
	{
		LWJGL.glActiveTexture(GL13.GL_TEXTURE0 + GL_BOUND_INDEX);
		LWJGL.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
		LWJGL.glActiveTexture(GL13.GL_TEXTURE0);
	}
	
	//endregion binding
	
	
	
}
