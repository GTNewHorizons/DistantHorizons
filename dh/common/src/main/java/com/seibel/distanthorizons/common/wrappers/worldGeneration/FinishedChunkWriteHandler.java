package com.seibel.distanthorizons.common.wrappers.worldGeneration;

#if MC_VER <= MC_1_7_10
import com.seibel.distanthorizons.common.wrappers.world.ServerLevelWrapper;
import com.seibel.distanthorizons.core.api.internal.SharedApi;
import com.seibel.distanthorizons.core.level.IDhLevel;
import com.seibel.distanthorizons.core.level.IDhServerLevel;
import com.seibel.distanthorizons.core.pos.DhChunkPos;
import com.seibel.distanthorizons.core.world.AbstractDhWorld;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

/**
 * Regenerates the LODs of finished chunks that a population changes afterward,
 * IE giant trees reaching beyond the chunks their population owns.
 * See {@link com.seibel.distanthorizons.common.wrappers.modAccessor.IHodgePodgeCommonAccessor#addFinishedChunkWriteListener}.
 */
public final class FinishedChunkWriteHandler
{
	private FinishedChunkWriteHandler() { }
	
	
	
	/** server thread only */
	public static void onFinishedChunkWrite(Chunk chunk)
	{
		AbstractDhWorld dhWorld = SharedApi.getAbstractDhWorld();
		if (dhWorld == null
			|| !(chunk.worldObj instanceof WorldServer))
		{
			return;
		}
		
		IDhLevel dhLevel = dhWorld.getLevel(ServerLevelWrapper.getWrapper((WorldServer) chunk.worldObj));
		if (dhLevel instanceof IDhServerLevel)
		{
			// written to the database right away, before MC can save the changed chunk
			((IDhServerLevel) dhLevel).regenerateLod(new DhChunkPos(chunk.xPosition, chunk.zPosition));
		}
	}
	
}
#endif
