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

package com.seibel.distanthorizons.core.dataObjects.render.textures;

import it.unimi.dsi.fastutil.ints.IntArrayList;

import java.util.concurrent.ConcurrentHashMap;

/** Stores each model quad's corners, UVs and normal once */
public class DhModelQuadTable
{
	/** one 4 word texel per corner */
	public static final int WORDS_PER_ENTRY = 16;
	
	public static final DhModelQuadTable INSTANCE = new DhModelQuadTable();
	
	
	
	private final IntArrayList entryWords = new IntArrayList();
	private final ConcurrentHashMap<DhBlockModelQuad, Integer> indexByQuad = new ConcurrentHashMap<>();
	/** entries not uploaded to the GPU yet */
	private int firstIndexPendingUpload = 0;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	private DhModelQuadTable() { }
	
	//endregion constructor
	
	
	
	//==============//
	// list methods //
	//==============//
	//region list methods
	
	public int getOrAddIndex(DhBlockModelQuad quad)
	{
		Integer index = this.indexByQuad.get(quad);
		return (index != null) ? index : this.addEntry(quad);
	}
	private synchronized int addEntry(DhBlockModelQuad quad)
	{
		// another thread may have added it first
		Integer existingIndex = this.indexByQuad.get(quad);
		if (existingIndex != null)
		{
			return existingIndex;
		}
		
		int index = this.entryWords.size() / WORDS_PER_ENTRY;
		for (int corner = 0; corner < 4; corner++)
		{
			int x = quad.cornerPositions[corner * 3];
			int y = quad.cornerPositions[corner * 3 + 1];
			int z = quad.cornerPositions[corner * 3 + 2];
			int u = quad.cornerUvBytes[corner * 2] & 0xFF;
			int v = quad.cornerUvBytes[corner * 2 + 1] & 0xFF;
			
			this.entryWords.add((x & 0xFFFF) | (y << 16));
			this.entryWords.add((z & 0xFFFF) | (u << 16) | (v << 24));
			this.entryWords.add(quad.packedNormal & 0xFFFF);
			this.entryWords.add(0);
		}
		this.indexByQuad.put(quad, index);
		return index;
	}
	
	public synchronized int getEntryCount() { return this.entryWords.size() / WORDS_PER_ENTRY; }
	
	public synchronized void clear()
	{
		this.indexByQuad.clear();
		this.entryWords.clear();
		this.firstIndexPendingUpload = 0;
	}
	
	//endregion list methods
	
	
	
	//=================//
	// upload handling //
	//=================//
	//region upload handling
	
	/** Returns the entries added since the last call */
	public synchronized PendingEntries getAndClearPendingUploadEntries()
	{
		int entryCount = this.getEntryCount() - this.firstIndexPendingUpload;
		if (entryCount <= 0)
		{
			return null;
		}
		
		int firstIndex = this.firstIndexPendingUpload;
		int[] pendingWords = new int[entryCount * WORDS_PER_ENTRY];
		this.entryWords.getElements(firstIndex * WORDS_PER_ENTRY, pendingWords, 0, pendingWords.length);
		this.firstIndexPendingUpload = this.getEntryCount();
		return new PendingEntries(firstIndex, pendingWords);
	}
	
	/** Makes every entry as pending again so they can be re-uploaded */
	public synchronized void resetPendingUploads() { this.firstIndexPendingUpload = 0; }
	
	//endregion upload handling
	
	
	
	//================//
	// helper classes //
	//================//
	//region helper classes
	
	public static class PendingEntries
	{
		public final int firstEntryIndex;
		public final int[] words;
		
		public PendingEntries(int firstEntryIndex, int[] words)
		{
			this.firstEntryIndex = firstEntryIndex;
			this.words = words;
		}
		
	}
	
	//endregion helper classes
	
	
	
}
