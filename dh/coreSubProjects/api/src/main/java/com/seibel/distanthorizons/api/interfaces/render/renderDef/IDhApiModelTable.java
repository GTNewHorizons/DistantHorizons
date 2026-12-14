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

package com.seibel.distanthorizons.api.interfaces.render.renderDef;

import java.nio.ByteBuffer;

/**
 * Handles uploading the model quad table
 * used by DH's quad record format.
 *
 * @since API 7.4.0
 * @version 2026-12-09
 */
public interface IDhApiModelTable
{
	/** Copies the given entries, 64 bytes each, into the table */
	void writeEntries(ByteBuffer entryBuffer, int firstEntryIndex, int entryCount);

	void tryCreateOrResize(int entryCount);

}
