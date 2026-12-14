package com.seibel.distanthorizons.core.api.internal.rendering;

import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.util.math.DhMat4f;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;

/**
 * Used to track the rendering state for the current frame.
 * 
 * @see ClientApi
 */
public class DhRenderState
{
	public DhMat4f mcModelViewMatrix = new DhMat4f();
	public DhMat4f mcProjectionMatrix = new DhMat4f();
	/** 
	 * percentage of time into the current client tick. <br><br>
	 * 
	 * Can be converted to a millisecond frametime 
	 * (IE time between frames in milliseconds) using the formula: <br>
	 * <code>
	 * (partialTickTime/20*1000)
	 * </code> <br>
	 * IE 60 FPS = 16.6 MS <br>
	 * 
	 * @link https://fpstoms.com/
	 * @see IMinecraftRenderWrapper#getPartialTickTime()
	 */
	public float partialTickTime = -1; 
	public IClientLevelWrapper clientLevelWrapper = null;
	
	/**
	 * This will generally be true if the player is: <br>
	 * - blinded <br>
	 * - under lava/water <br>
	 * <br>
	 * In those cases some rendering logic may need to be changed
	 * to look correct.
	 */
	public boolean vanillaFogEnabled = false;
	
	/**
	 * Mirrors vanilla's F3+U frustum capture. <br>
	 * While true LODs are culled with the frustum captured by the first
	 * main camera render pass after {@link #captureCullingFrustum()}.
	 */
	public boolean cullingFrustumCaptured = false;
	/**
	 * Identifies the latest F3+U press. <br>
	 * Each level's renderer compares this against the count it last captured at,
	 * so pressing F3+U again while captured triggers a recapture
	 * and levels that haven't captured since the latest press don't use an old frustum.
	 */
	public int cullingFrustumCaptureCount = 0;
	
	
	
	//========//
	// checks //
	//========//
	//region
	
	public String unableToRenderBecause()
	{
		String errorReasons = "";
		
		// the matrix may be the identity matrix or and old/incorrect matrix
		// but we did set it at least once before this
		if (this.mcModelViewMatrix == null)
		{
			errorReasons += "no MVM Matrix, ";
		}
		
		if (this.mcProjectionMatrix == null)
		{
			errorReasons += "no Projection Matrix, ";
		}
		
		if (this.partialTickTime == -1)
		{
			errorReasons += "no Frame Time, ";
		}
		
		if (this.clientLevelWrapper == null)
		{
			errorReasons += "no Level Wrapper, ";
		}
		
		return errorReasons;
	}
	
	public void canRenderOrThrow() throws IllegalStateException
	{
		String errorReasons = this.unableToRenderBecause();
		if (!errorReasons.isEmpty())
		{
			throw new IllegalStateException(errorReasons);
		}
	}
	
	//endregion
	
	
	
	//================//
	// helper methods //
	//================//
	//region
	
	/** Called when the world is closed so the last rendered level can be garbage collected. */
	public void clearLevelReferences() { this.clientLevelWrapper = null; }
	
	/** F3+U, also (re)captures the frustum if one is already captured */
	public void captureCullingFrustum()
	{
		this.cullingFrustumCaptured = true;
		this.cullingFrustumCaptureCount++;
	}
	/** Shift+F3+U */
	public void releaseCullingFrustum() { this.cullingFrustumCaptured = false; }
	
	//endregion
	
	
	
}
