package com.seibel.distanthorizons.core.util.objects.posMap;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

/**
 * Same as {@link Dh2DPosObjectMap} but stores primitive ints
 * to prevent primitive boxing. <br><br>
 *
 * Not thread safe.
 * 
 * @see Dh2DPosObjectMap
 */
public class Dh2DPosIntMap
{
	private final Long2IntOpenHashMap valueByEncodedPos = new Long2IntOpenHashMap();
	
	
	
	//=============//
	// constructor //
	//=============//
	
	/** @param defaultValue returned by {@link Dh2DPosIntMap#get} for positions that haven't been set */
	public Dh2DPosIntMap(int defaultValue) { this.valueByEncodedPos.defaultReturnValue(defaultValue); }
	
	
	
	//=========//
	// methods //
	//=========//
	
	/** @return the default value if nothing is stored at the given position */
	public int get(int blockX, int blockZ) { return this.valueByEncodedPos.get(Dh2DPosMapUtil.encode(blockX, blockZ)); }
	
	public void put(int blockX, int blockZ, int value) { this.valueByEncodedPos.put(Dh2DPosMapUtil.encode(blockX, blockZ), value); }
	
	
	
}
