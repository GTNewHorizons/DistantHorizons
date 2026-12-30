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

package com.seibel.distanthorizons.api.enums.worldGeneration;

/**
 * DOWN_SAMPLED, <br>
 * 
 * EMPTY, <br>
 * STRUCTURE_START, <br>
 * STRUCTURE_REFERENCE, <br>
 * BIOMES, <br>
 * NOISE, <br>
 * SURFACE, <br>
 * ROUGH_FEATURES, <br>
 * CARVERS, <br>
 * LIQUID_CARVERS, <br>
 * TERRAIN, <br>
 * FEATURES, <br>
 * LIGHT, <br>
 *
 * @author James Seibel
 * @version 2023-4-20
 * @since API 1.0.0
 */
public enum EDhApiWorldGenerationStep
{
	// Internal TODO: multiply all values by 10 and migrate the old data over so we can put new gen steps in-between existing ones 
	
	/** 
	 * Only used for server-side retrieval or other non-native data sources.
	 * This denotes that the given datasource was created using lower quality LOD data from above it in the quad tree. <br>
	 * 
	 * This isn't a valid option for queuing world generation.
	 */
	DOWN_SAMPLED(-1, "down_sampled"),
	
	EMPTY(0, "empty"),
	STRUCTURE_START(1, "structure_start"),
	STRUCTURE_REFERENCE(2, "structure_reference"),
	BIOMES(3, "biomes"),
	NOISE(4, "noise"),
	SURFACE(5, "surface"),
	
	CARVERS(6, "carvers"),
	/**
	 * Only used by DH's rough surface generator. <br><br>
	 *
	 * This is below {@link #FEATURES} so chunk generation
	 * will still replace it, while higher than {@link #SURFACE} so block models (ie grass)
	 * will render. <br>
	 *
	 * Shares its value with {@link #CARVERS} since there isn't room between
	 * {@link #SURFACE} and {@link #FEATURES}
	 * and changing the existing values would break saved data.
	 *
	 * @since API 7.4.0
	 */
	ROUGH_FEATURES(6, "rough_features"),
	
	LIQUID_CARVERS(7, "liquid_carvers"),
	/**
	 * replaced surface, carvers, and liquid carvers in MC 26.3+ 
	 * @since API 7.1.0 
	 */
	TERRAIN(7, "terrain"),
	
	FEATURES(8, "features"),
	LIGHT(9, "light");
	
	
	
	/** used when serializing this enum. */
	public final String name;
	public final byte value;
	
	
	EDhApiWorldGenerationStep(int value, String name) 
	{ 
		this.value = (byte) value; 
		this.name = name; 
	}
	
	
	//=========//
	// parsing //
	//=========//
	
	/** @return null if the value doesn't correspond to a {@link EDhApiWorldGenerationStep}. */
	public static EDhApiWorldGenerationStep fromValue(int value)
	{
		for (EDhApiWorldGenerationStep genStep : EDhApiWorldGenerationStep.values())
		{
			if (genStep.value == value)
			{
				return genStep;
			}
		}
		
		return null;
	}
	
	/** @return null if the value doesn't correspond to a {@link EDhApiWorldGenerationStep}. */
	public static EDhApiWorldGenerationStep fromName(String name)
	{
		for (EDhApiWorldGenerationStep genStep : EDhApiWorldGenerationStep.values())
		{
			if (genStep.name.equals(name))
			{
				return genStep;
			}
		}
		
		return null;
	}
	
}
