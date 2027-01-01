package com.seibel.distanthorizons.core.render;

import com.seibel.distanthorizons.api.enums.config.EDhApiDepthRange;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import com.seibel.distanthorizons.core.api.internal.rendering.DhRenderState;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dependencyInjection.ModAccessorInjector;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.util.RenderUtil;
import com.seibel.distanthorizons.core.util.math.DhMat4f;
import com.seibel.distanthorizons.core.util.math.DhVec3f;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.modAccessor.IIrisAccessor;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import com.seibel.distanthorizons.coreapi.util.MathUtil;

/**
 * Describes how far the camera is currently zoomed in
 * and which area of the world is visible through it.
 */
public class CameraZoom
{
	private static final IMinecraftRenderWrapper MC_RENDER = SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class);
	private static final IIrisAccessor IRIS_ACCESSOR = ModAccessorInjector.INSTANCE.get(IIrisAccessor.class);
	
	public static final double NOT_ZOOMED_MAGNIFICATION = 1.0;
	
	/**
	 * The smallest camera magnification that's considered an intentional zoom. <br>
	 * Vanilla FOV effects (IE drawing a bow or swimming underwater) shrink the FOV 
	 * slightly and shouldn't cause LODs to reload. 
	 */
	private static final double MIN_ZOOM_MAGNIFICATION = 1.5;
	/**
	 * How much wider the zoom quality cone is than the zoomed camera's actual FOV.
	 * @see CameraZoom#coneTanHalfAngle
	 */
	private static final double ZOOM_CONE_PADDING_MULTIPLIER = 1.5;
	
	
	public static final CameraZoom INSTANCE = CameraZoom.createNotZoomed();
	private static final CameraZoom NOT_ZOOMED = CameraZoom.createNotZoomed();

	/** re-used to reduce GC pressure */
	private static final DhApiMat4f IRIS_INVERSE_MVM_PROJECTION_MATRIX = new DhApiMat4f();
	
	
	
	/** how many times larger objects appear on screen compared to the player's FOV setting */
	public double magnification;
	
	/**
	 * The tangent of half the zoom cone's horizontal angle. <br>
	 * The cone is slightly wider than the zoomed camera's FOV so LODs
	 * just off screen can start loading before the camera pans over them.
	 */
	public double coneTanHalfAngle;
	
	/** the camera's look direction projected onto the XZ plane, normalized */
	public double lookDirectionX;
	/** the camera's look direction projected onto the XZ plane, normalized */
	public double lookDirectionZ;
	
	/** how far along the look direction the zoomed camera can see the level */
	public double maxViewDistanceInBlocks;

	/** where the crosshair hits the LODs */
	public double crosshairTargetBlockPosX;
	/** where the crosshair hits the LODs */
	public double crosshairTargetBlockPosZ;
	public boolean hasCrosshairTarget = false;
	
	
	
	//==============//
	// constructors //
	//==============//
	//region
	
	private static CameraZoom createNotZoomed() { return new CameraZoom(NOT_ZOOMED_MAGNIFICATION, 0.0, 0.0, 0.0, 0.0); }
	public CameraZoom copy()
	{
		CameraZoom copy = CameraZoom.createNotZoomed();
		copy.set(this);
		return copy;
	}
	private CameraZoom(double magnification, double coneTanHalfAngle, double lookDirectionX, double lookDirectionZ, double maxViewDistanceInBlocks)
	{
		this.magnification = magnification;
		this.coneTanHalfAngle = coneTanHalfAngle;
		this.lookDirectionX = lookDirectionX;
		this.lookDirectionZ = lookDirectionZ;
		this.maxViewDistanceInBlocks = maxViewDistanceInBlocks;
	}
	
	//endregion
	
	
	
	//==========//
	// updating //
	//==========//
	//region
	
	/**
	 * Updates the given zoom with how far the camera is currently zoomed in
	 * (IE when using a spyglass or zoom mod)
	 * and which direction the zoomed camera is looking. <br><br>
	 *
	 * Sets the input to {@link CameraZoom#NOT_ZOOMED} if the camera isn't zoomed in or zoomed quality increasing is disabled
	 */
	public void update(DhRenderState renderState)
	{
		if (!Config.Client.Advanced.Graphics.Quality.increaseQualityWhenZoomedIn.get())
		{
			// zoom quality disabled
			this.set(CameraZoom.NOT_ZOOMED);
			return;
		}
		
		// will be null before the first frame has rendered
		DhApiMat4f projectionMatrix = renderState.mcProjectionMatrix;
		if (projectionMatrix == null)
		{
			this.set(CameraZoom.NOT_ZOOMED);
			return;
		}
		
		if (projectionMatrix.equals(DhMat4f.IDENTITY))
		{
			// on some MC versions the model view and projection matrices are
			// pre-multiplied together and stored in the model view matrix
			projectionMatrix = renderState.mcModelViewMatrix;
			if (projectionMatrix == null)
			{
				this.set(CameraZoom.NOT_ZOOMED);
				return;
			}
		}
		
		
		
		// For a perspective projection this row's length is the cotangent of half the vertical FOV.
		// The row's length is used instead of m11 alone so the FOV can also be read from
		// pre-multiplied matrices, where the row is rotated by the model view's unit length rotation rows.
		double projectionYScale = Math.sqrt(
			MathUtil.pow2(projectionMatrix.m10)
				+ MathUtil.pow2(projectionMatrix.m11)
				+ MathUtil.pow2(projectionMatrix.m12));
		double fovSettingYScale = 1.0 / Math.tan(Math.toRadians(MC_RENDER.getFovSetting()) / 2.0);
		
		// how many times larger objects appear on screen compared to the player's FOV setting
		double magnification = projectionYScale / fovSettingYScale;
		if (magnification < MIN_ZOOM_MAGNIFICATION)
		{
			// ignores minor FOV reductions (IE vanilla FOV effects), 
			// FOV increases (IE sprinting), 
			// and non-perspective projections (IE shadow map rendering)
			this.set(CameraZoom.NOT_ZOOMED);
			return;
		}
		
		// limit how much additional detail a strong zoom (IE a spyglass) can request,
		// since each additional detail level quadruples the number of LODs that need to be loaded
		double quadraticBase = Config.Client.Advanced.Graphics.Quality.horizontalQuality.get().quadraticBase;
		double maxMagnification = Math.pow(quadraticBase, Config.Client.Advanced.Graphics.Quality.maxZoomQualityIncrease.get());
		magnification = Math.min(magnification, maxMagnification);
		
		// LOD detail is selected in 2D so only the look direction's horizontal component matters
		DhVec3f lookAtVector = MC_RENDER.getLookAtVector();
		double lookLengthXZ = Math.sqrt(MathUtil.pow2(lookAtVector.x) + MathUtil.pow2(lookAtVector.z));
		if (lookLengthXZ < 0.1)
		{
			// looking almost straight up or down,
			// no horizontal direction is being zoomed at
			this.set(CameraZoom.NOT_ZOOMED);
			return;
		}
		
		// same as the vertical FOV above, just for the horizontal FOV
		double projectionXScale = Math.sqrt(
			MathUtil.pow2(projectionMatrix.m00)
				+ MathUtil.pow2(projectionMatrix.m01)
				+ MathUtil.pow2(projectionMatrix.m02));
		double coneTanHalfAngle = (1.0 / projectionXScale) * ZOOM_CONE_PADDING_MULTIPLIER;
		
		IClientLevelWrapper clientLevelWrapper = renderState.clientLevelWrapper;
		if (clientLevelWrapper == null)
		{
			// no level is loaded
			this.set(CameraZoom.NOT_ZOOMED);
			return;
		}
		int levelMinY = clientLevelWrapper.getMinHeight();
		int levelMaxY = levelMinY + clientLevelWrapper.getMaxHeight();
		double cameraY = MC_RENDER.getCameraExactPosition().y;

		double lookPitchInRadians = Math.atan2(lookAtVector.y, lookLengthXZ);
		double halfVerticalFovInRadians = Math.atan(1.0 / projectionYScale);
		double topEdgePitchInRadians = lookPitchInRadians + halfVerticalFovInRadians;
		double bottomEdgePitchInRadians = lookPitchInRadians - halfVerticalFovInRadians;

		double maxViewDistanceInBlocks = Double.MAX_VALUE;
		if (topEdgePitchInRadians < 0.0)
		{
			// the top of the view hits the level's floor
			maxViewDistanceInBlocks = (cameraY - levelMinY) / Math.tan(-topEdgePitchInRadians);
		}
		else if (bottomEdgePitchInRadians > 0.0)
		{
			// the bottom of the view passes the level's ceiling
			maxViewDistanceInBlocks = (levelMaxY - cameraY) / Math.tan(bottomEdgePitchInRadians);
		}

		
		this.set(
			magnification, coneTanHalfAngle,
			lookAtVector.x / lookLengthXZ, lookAtVector.z / lookLengthXZ,
			maxViewDistanceInBlocks);
	}
	
	private void set(CameraZoom that)
	{
		this.set(that.magnification, that.coneTanHalfAngle, that.lookDirectionX, that.lookDirectionZ, that.maxViewDistanceInBlocks);
		this.crosshairTargetBlockPosX = that.crosshairTargetBlockPosX;
		this.crosshairTargetBlockPosZ = that.crosshairTargetBlockPosZ;
		this.hasCrosshairTarget = that.hasCrosshairTarget;
	}
	private void set(double magnification, double coneTanHalfAngle, double lookDirectionX, double lookDirectionZ, double maxViewDistanceInBlocks)
	{
		this.magnification = magnification;
		this.coneTanHalfAngle = coneTanHalfAngle;
		this.lookDirectionX = lookDirectionX;
		this.lookDirectionZ = lookDirectionZ;
		this.maxViewDistanceInBlocks = maxViewDistanceInBlocks;
	}
	
	/** Sets the crosshair target from DH's depth at the center of the screen */
	public void setCrosshairTarget(float centerDepth, RenderParam renderParams)
	{
		// nothing is drawn at the crosshair
		if (centerDepth == renderParams.renderDefinition.getDepthDirection().farDepth)
		{
			this.hasCrosshairTarget = false;
			return;
		}
		
		// the screen center is at 0, 0
		float ndcZ = (renderParams.renderDefinition.getDepthRange() == EDhApiDepthRange.ZERO_TO_POS_ONE) ? centerDepth : (centerDepth * 2.0f) - 1.0f;
		DhApiMat4f inverseMvmProjectionMatrix = renderParams.dhInverseMvmProjectionMatrix;
		if (IRIS_ACCESSOR != null
			&& IRIS_ACCESSOR.isShaderPackInUse())
		{
			// Iris doesn't limit its near clip plane
			inverseMvmProjectionMatrix = IRIS_INVERSE_MVM_PROJECTION_MATRIX;
			RenderUtil.setProjectionMatrix(inverseMvmProjectionMatrix, renderParams.mcProjectionMatrix, renderParams.renderDefinition, renderParams.nearClipPlane);
			inverseMvmProjectionMatrix.multiply(renderParams.dhModelViewMatrix);
			inverseMvmProjectionMatrix.invert();
		}
		float cameraOffsetX = (inverseMvmProjectionMatrix.m02 * ndcZ) + inverseMvmProjectionMatrix.m03;
		float cameraOffsetZ = (inverseMvmProjectionMatrix.m22 * ndcZ) + inverseMvmProjectionMatrix.m23;
		float cameraOffsetW = (inverseMvmProjectionMatrix.m32 * ndcZ) + inverseMvmProjectionMatrix.m33;
		
		this.crosshairTargetBlockPosX = renderParams.exactCameraPosition.x + (cameraOffsetX / cameraOffsetW);
		this.crosshairTargetBlockPosZ = renderParams.exactCameraPosition.z + (cameraOffsetZ / cameraOffsetW);
		this.hasCrosshairTarget = true;
	}
	/** Returns the crosshair target while zoomed in, otherwise the given position */
	public DhBlockPos2D getTargetBlockPos(DhBlockPos2D playerPos)
	{
		if (this.magnification > NOT_ZOOMED_MAGNIFICATION
			&& this.hasCrosshairTarget)
		{
			return new DhBlockPos2D((int) this.crosshairTargetBlockPosX, (int) this.crosshairTargetBlockPosZ);
		}

		return playerPos;
	}
	
	//endregion
	
	
	
	//==============//
	// intersection //
	//==============//
	//region
	
	/**
	 * Returns true if any part of the given circle is visible through the zoomed camera. <br>
	 * The check is done in 2D on the XZ plane.
	 */
	public boolean coneIntersectsCircle(
		double coneOriginX, double coneOriginZ, 
		double circleCenterX, double circleCenterZ, double circleRadius)
	{
		double offsetX = circleCenterX - coneOriginX;
		double offsetZ = circleCenterZ - coneOriginZ;
		
		double distanceAlongLook = (offsetX * this.lookDirectionX) + (offsetZ * this.lookDirectionZ);
		if (distanceAlongLook < -circleRadius)
		{
			// entirely behind the camera
			return false;
		}
		
		if (distanceAlongLook - circleRadius > this.maxViewDistanceInBlocks)
		{
			// past where the camera can see the level
			return false;
		}

		// 2D cross product, how far the circle's center is from the camera's look line
		double distanceAcrossLook = Math.abs((offsetX * this.lookDirectionZ) - (offsetZ * this.lookDirectionX));
		return distanceAcrossLook <= (distanceAlongLook * this.coneTanHalfAngle) + circleRadius;
	}
	
	/** Returns the horizontal angle in radians between the look direction and the nearest edge of the given circle. */
	public double getAngleFromLookDirection(double originX, double originZ, double circleCenterX, double circleCenterZ, double circleRadius)
	{
		double offsetX = circleCenterX - originX;
		double offsetZ = circleCenterZ - originZ;
		
		double distanceAlongLook = (offsetX * this.lookDirectionX) + (offsetZ * this.lookDirectionZ);
		// circles the look line passes through are at 0
		double distanceAcrossLook = Math.max(0.0, Math.abs((offsetX * this.lookDirectionZ) - (offsetZ * this.lookDirectionX)) - circleRadius);
		return Math.atan2(distanceAcrossLook, distanceAlongLook);
	}
	
	//endregion
	
	
	
}
