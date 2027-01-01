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

package com.seibel.distanthorizons.core.level;

import com.seibel.distanthorizons.core.pos.DhChunkPos;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IServerLevelWrapper;

import java.util.Map;

public interface IDhServerLevel extends IDhLevel
{
    IServerLevelWrapper getServerLevelWrapper();
	
	/** Saves the given chunk hashes, all in one transaction. */
	void saveChunkHashes(Map<DhChunkPos, Integer> chunkHashByPos);
	
	/**
	 * Marks the LOD of the 4x4 chunk section containing this chunk as not generated,
	 * so world generation creates it again, e.g. because the chunk changed after its LOD was built
	 * and the change can't be read anymore. The old LOD stays visible until then. <br>
	 * Synchronous, the change is written to the database once this returns.
	 */
	void regenerateLod(DhChunkPos chunkPos);
	
}
