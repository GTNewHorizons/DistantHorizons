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

package com.seibel.distanthorizons.common.render.openGl.postProcessing.fog;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiHeightFogDirection;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiHeightFogMixMode;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiFogRenderParam;
import com.seibel.distanthorizons.common.render.openGl.glObject.shader.GlShaderProgram;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.util.LodUtil;

/** The fog uniforms of one shader program, looked up once */
public class GlDhFogUniforms
{
	private final GlShaderProgram shader;
	
	// fog uniforms
	public int uFogColor;
	public int uFogScale;
	public int uFogVerticalScale;
	public int uFogFalloffType;
	
	// far fog
	public int uFarFogStart;
	public int uFarFogLength;
	public int uFarFogMin;
	public int uFarFogRange;
	public int uFarFogDensity;
	
	// height fog
	public int uHeightFogStart;
	public int uHeightFogLength;
	public int uHeightFogMin;
	public int uHeightFogRange;
	public int uHeightFogDensity;
	
	public int uHeightFogEnabled;
	public int uHeightFogFalloffType;
	public int uHeightBasedOnCamera;
	public int uHeightFogBaseHeight;
	public int uHeightFogAppliesUp;
	public int uHeightFogAppliesDown;
	public int uUseSphericalFog;
	public int uHeightFogMixingMode;
	public int uCameraBlockYPos;
	
	
	
	public GlDhFogUniforms(GlShaderProgram shader)
	{
		this.shader = shader;
		
		// Fog uniforms
		this.uFogScale = this.shader.getUniformLocation("uFogScale");
		this.uFogVerticalScale = this.shader.getUniformLocation("uFogVerticalScale");
		this.uFogColor = this.shader.getUniformLocation("uFogColor");
		this.uFogFalloffType = this.shader.getUniformLocation("uFogFalloffType");
		
		// fog config
		this.uFarFogStart = this.shader.getUniformLocation("uFarFogStart");
		this.uFarFogLength = this.shader.getUniformLocation("uFarFogLength");
		this.uFarFogMin = this.shader.getUniformLocation("uFarFogMin");
		this.uFarFogRange = this.shader.getUniformLocation("uFarFogRange");
		this.uFarFogDensity = this.shader.getUniformLocation("uFarFogDensity");
		
		// height fog
		this.uHeightFogStart = this.shader.getUniformLocation("uHeightFogStart");
		this.uHeightFogLength = this.shader.getUniformLocation("uHeightFogLength");
		this.uHeightFogMin = this.shader.getUniformLocation("uHeightFogMin");
		this.uHeightFogRange = this.shader.getUniformLocation("uHeightFogRange");
		this.uHeightFogDensity = this.shader.getUniformLocation("uHeightFogDensity");
		
		this.uHeightFogEnabled = this.shader.getUniformLocation("uHeightFogEnabled");
		this.uHeightFogFalloffType = this.shader.getUniformLocation("uHeightFogFalloffType");
		this.uHeightBasedOnCamera = this.shader.getUniformLocation("uHeightBasedOnCamera");
		this.uHeightFogBaseHeight = this.shader.getUniformLocation("uHeightFogBaseHeight");
		this.uHeightFogAppliesUp = this.shader.getUniformLocation("uHeightFogAppliesUp");
		this.uHeightFogAppliesDown = this.shader.getUniformLocation("uHeightFogAppliesDown");
		this.uUseSphericalFog = this.shader.getUniformLocation("uUseSphericalFog");
		this.uHeightFogMixingMode = this.shader.getUniformLocation("uHeightFogMixingMode");
		this.uCameraBlockYPos = this.shader.getUniformLocation("uCameraBlockYPos");
	}
	
	/** Requires the shader program to be bound */
	public void setUniforms(RenderParam renderParams, DhApiFogRenderParam fogRenderParams)
	{
		int lodDrawDistance = Config.Client.Advanced.Graphics.Quality.lodChunkRenderDistanceRadius.get() * LodUtil.CHUNK_WIDTH;
		
		// Fog uniforms
		this.shader.setUniform(this.uFogColor, fogRenderParams.getFogColor());
		this.shader.setUniform(this.uFogScale, 1.f / lodDrawDistance);
		this.shader.setUniform(this.uFogVerticalScale, 1.f / renderParams.clientLevelWrapper.getMaxHeight());
		this.shader.setUniform(this.uFogFalloffType, fogRenderParams.getFarFogFalloff().value);
		
		
		// fog config
		this.shader.setUniform(this.uFarFogStart, fogRenderParams.getFarFogStartPercent());
		this.shader.setUniform(this.uFarFogLength, fogRenderParams.getFarFogEndPercent() - fogRenderParams.getFarFogStartPercent());
		this.shader.setUniform(this.uFarFogMin, fogRenderParams.getFarFogMinThickness());
		this.shader.setUniform(this.uFarFogRange, fogRenderParams.getFarFogMaxThickness() - fogRenderParams.getFarFogMinThickness());
		this.shader.setUniform(this.uFarFogDensity, fogRenderParams.getFarFogDensity());
		
		
		// height config
		EDhApiHeightFogMixMode heightFogMixingMode = fogRenderParams.getHeightFogMixingMode();
		boolean heightFogEnabled = 
			heightFogMixingMode != EDhApiHeightFogMixMode.SPHERICAL 
			&& heightFogMixingMode != EDhApiHeightFogMixMode.CYLINDRICAL;
		boolean useSphericalFog = heightFogMixingMode == EDhApiHeightFogMixMode.SPHERICAL;
		EDhApiHeightFogDirection heightFogDirection = fogRenderParams.getHeightFogDirection();
		
		this.shader.setUniform(this.uHeightFogStart, fogRenderParams.getHeightFogStartPercent());
		this.shader.setUniform(this.uHeightFogLength, fogRenderParams.getHeightFogEndPercent() - fogRenderParams.getHeightFogStartPercent());
		this.shader.setUniform(this.uHeightFogMin, fogRenderParams.getFarFogMinThickness());
		this.shader.setUniform(this.uHeightFogRange, fogRenderParams.getFarFogMaxThickness() - fogRenderParams.getFarFogMinThickness());
		this.shader.setUniform(this.uHeightFogDensity, fogRenderParams.getFarFogDensity());
		
		
		this.shader.setUniform(this.uHeightFogEnabled, heightFogEnabled);
		this.shader.setUniform(this.uHeightFogFalloffType, fogRenderParams.getHeightFogFalloff().value);
		this.shader.setUniform(this.uHeightFogBaseHeight, fogRenderParams.getHeightFogBaseHeight());
		this.shader.setUniform(this.uHeightBasedOnCamera, heightFogDirection.basedOnCamera);
		this.shader.setUniform(this.uHeightFogAppliesUp, heightFogDirection.fogAppliesUp);
		this.shader.setUniform(this.uHeightFogAppliesDown, heightFogDirection.fogAppliesDown);
		this.shader.setUniform(this.uUseSphericalFog, useSphericalFog);
		this.shader.setUniform(this.uHeightFogMixingMode, heightFogMixingMode.value);
		this.shader.setUniform(this.uCameraBlockYPos, (float)renderParams.exactCameraPosition.y);
	}
	
}
