package com.seibel.distanthorizons.forge17.modAccessor;

import com.seibel.distanthorizons.common.wrappers.modAccessor.IHodgePodgeCommonAccessor;
import com.seibel.distanthorizons.core.logging.DhLogger;
import com.seibel.distanthorizons.core.logging.DhLoggerBuilder;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeChunkManager;

import com.mitchej123.hodgepodge.ChunkPopulationHelper;
import com.mitchej123.hodgepodge.SimulationDistanceHelper;

import java.lang.reflect.Method;
import java.util.function.Consumer;

public class HodgePodgeAccessor implements IHodgePodgeCommonAccessor
{
	private static final DhLogger LOGGER = new DhLoggerBuilder().build();

	/**
	 * SimulationDistanceHelper.setTicketSimulation(Ticket, boolean),
	 * null if the installed HodgePodge version doesn't have it yet. <br>
	 * Looked up via reflection so DH can still be compiled against and run with older versions.
	 */
	private static final Method SET_TICKET_SIMULATION_METHOD = getSetTicketSimulationMethod();
	
	/** false if the installed HodgePodge version doesn't track chunk populations yet */
	private static final boolean POPULATION_TRACKING_AVAILABLE = isPopulationTrackingAvailable();



	@Override
	public String getModName() { return "HodgePodge"; }



	//============//
	// simulation //
	//============//
	//region

	@Override
	public void excludeTicketFromSimulation(ForgeChunkManager.Ticket ticket)
	{
		if (SET_TICKET_SIMULATION_METHOD == null)
		{
			LOGGER.warn("HodgePodge: installed version doesn't support excluding tickets from simulation, "
				+ "with simulation distance enabled the chunks DH generates will be simulated while they're loaded. Update HodgePodge to fix this.");
			return;
		}

		try
		{
			SET_TICKET_SIMULATION_METHOD.invoke(null, ticket, false);
		}
		catch (ReflectiveOperationException e)
		{
			LOGGER.warn("HodgePodge: failed to exclude DH's world gen ticket from simulation, error: ["+e+"].", e);
		}
	}

	private static Method getSetTicketSimulationMethod()
	{
		try
		{
			return SimulationDistanceHelper.class.getMethod("setTicketSimulation", ForgeChunkManager.Ticket.class, boolean.class);
		}
		catch (NoSuchMethodException e)
		{
			return null;
		}
	}

	//endregion



	//============//
	// population //
	//============//
	//region

	@Override
	public boolean isChunkFinished(Chunk chunk)
	{ return POPULATION_TRACKING_AVAILABLE ? PopulationApi.isFinished(chunk) : chunk.isTerrainPopulated; }

	@Override
	public void addFinishedChunkWriteListener(Consumer<Chunk> listener)
	{
		if (!POPULATION_TRACKING_AVAILABLE)
		{
			LOGGER.warn("HodgePodge: installed version doesn't track chunk populations, "
				+ "LODs of chunks large world gen features (IE giant trees) write into after their LOD was built won't be updated. Update HodgePodge to fix this.");
			return;
		}
		
		PopulationApi.addFinishedChunkWriteListener(listener);
	}

	private static boolean isPopulationTrackingAvailable()
	{
		try
		{
			Class.forName("com.mitchej123.hodgepodge.ChunkPopulationHelper", false, HodgePodgeAccessor.class.getClassLoader());
			return true;
		}
		catch (ClassNotFoundException e)
		{
			return false;
		}
	}

	/** Only loaded if {@link #POPULATION_TRACKING_AVAILABLE}, older HodgePodge versions don't have these classes. */
	private static class PopulationApi
	{
		static boolean isFinished(Chunk chunk) { return ChunkPopulationHelper.isFinished(chunk); }

		static void addFinishedChunkWriteListener(Consumer<Chunk> listener) { ChunkPopulationHelper.addFinishedChunkWriteListener(listener::accept); }
	}

	//endregion



}
