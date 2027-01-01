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

package com.seibel.distanthorizons.common.wrappers.modAccessor;
import com.seibel.distanthorizons.core.wrapperInterfaces.modAccessor.IHodgePodgeAccessor;
#if MC_VER == MC_1_7_10
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeChunkManager;

import java.util.function.Consumer;
#endif

public interface IHodgePodgeCommonAccessor extends IHodgePodgeAccessor
{
	#if MC_VER == MC_1_7_10
	void excludeTicketFromSimulation(ForgeChunkManager.Ticket ticket);
	
	/**
	 * Whether the own, west, north and north-west populations of the chunk ran, so it has all its blocks. <br>
	 * Only checks {@code isTerrainPopulated} with HodgePodge versions that don't track populations.
	 */
	boolean isChunkFinished(Chunk chunk);
	
	/**
	 * The listener is called on the server thread for blocks a population changes in finished chunks,
	 * right before they change. Does nothing with HodgePodge versions that don't track populations.
	 */
	void addFinishedChunkWriteListener(Consumer<Chunk> listener);
	#endif
}
