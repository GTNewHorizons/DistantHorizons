package com.seibel.distanthorizons.core.util.objects.posMap;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * A map keyed by X/Z positions. <br><br>
 *
 * Positions are packed into a long internally so lookups don't allocate,
 * that encoding should never leave this class. <br><br>
 *
 * Not thread safe.
 * 
 * @see Dh2DPosIntMap
 */
public class Dh2DPosObjectMap<V>
{
	private final Long2ObjectOpenHashMap<V> valueByEncodedPos;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region constructor
	
	public Dh2DPosObjectMap() { this.valueByEncodedPos = new Long2ObjectOpenHashMap<>(); }
	public Dh2DPosObjectMap(int expectedSize) { this.valueByEncodedPos = new Long2ObjectOpenHashMap<>(expectedSize); }
	
	//endregion constructor
	
	
	
	//=========//
	// methods //
	//=========//
	//region methods
	
	/** @return null if nothing is stored at the given position */
	@Nullable
	public V get(int blockX, int blockZ) { return this.valueByEncodedPos.get(Dh2DPosMapUtil.encode(blockX, blockZ)); }
	
	public void put(int blockX, int blockZ, V value) { this.valueByEncodedPos.put(Dh2DPosMapUtil.encode(blockX, blockZ), value); }
	
	/** doesn't allocate a lambda per call, unlike the backing map's computeIfAbsent */
	public V computeIfAbsent(int blockX, int blockZ, Supplier<V> valueSupplier)
	{
		long encodedPos = Dh2DPosMapUtil.encode(blockX, blockZ);
		V value = this.valueByEncodedPos.get(encodedPos);
		if (value == null)
		{
			value = valueSupplier.get();
			this.valueByEncodedPos.put(encodedPos, value);
		}
		return value;
	}
	
	public void putAll(Dh2DPosObjectMap<V> other) { this.valueByEncodedPos.putAll(other.valueByEncodedPos); }
	
	public Collection<V> values() { return this.valueByEncodedPos.values(); }
	
	public int size() { return this.valueByEncodedPos.size(); }
	public boolean isEmpty() { return this.valueByEncodedPos.isEmpty(); }
	
	public void forEach(IColumnConsumer<V> consumer)
	{
		for (Long2ObjectMap.Entry<V> entry : this.valueByEncodedPos.long2ObjectEntrySet())
		{
			long encodedPos = entry.getLongKey();
			consumer.accept(Dh2DPosMapUtil.decodeX(encodedPos), Dh2DPosMapUtil.decodeZ(encodedPos), entry.getValue());
		}
	}
	
	//endregion methods
	
	
	
	//================//
	// helper classes //
	//================//
	//region helper classes
	
	@FunctionalInterface
	public interface IColumnConsumer<V>
	{
		void accept(int blockX, int blockZ, V value);
	}
	
	//endregion helper classes
	
	
	
}
