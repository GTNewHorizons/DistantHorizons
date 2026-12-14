package com.seibel.distanthorizons.forge112.modCompat.gregtech;

import com.seibel.distanthorizons.forge112.mixins.client.gregtech.AccessorCableRenderer;
import gregtech.api.pipenet.block.BlockPipe;
import gregtech.api.pipenet.block.IPipeType;
import gregtech.api.pipenet.tile.IPipeTile;
import gregtech.api.unification.material.Material;
import gregtech.client.renderer.pipe.CableRenderer;
import gregtech.client.renderer.pipe.FluidPipeRenderer;
import gregtech.client.renderer.pipe.ItemPipeRenderer;
import gregtech.client.renderer.pipe.PipeRenderer;
import gregtech.client.renderer.texture.Textures;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import org.apache.commons.lang3.tuple.Pair;

public class GregTech
{
	public static Integer getCableColor(Block block, int x, int y, int z)
	{
		return getPipeColor(block, x, y, z, CableRenderer.INSTANCE);
	}
	
	public static Integer getFluidPipeColor(Block block, int x, int y, int z)
	{
		return getPipeColor(block, x, y, z, FluidPipeRenderer.INSTANCE);
	}
	
	public static Integer getItemPipeColor(Block block, int x, int y, int z)
	{
		return getPipeColor(block, x, y, z, ItemPipeRenderer.INSTANCE);
	}
	
	private static Integer getPipeColor(Block block, int x, int y, int z, PipeRenderer renderer)
	{
		if (!(block instanceof BlockPipe))
		{
			return null;
		}
		
		BlockPos blockPos = new BlockPos(x, y, z);
		TileEntity tileEntity = Minecraft.getMinecraft().world.getChunk(blockPos).getTileEntityMap().get(blockPos);
		if (tileEntity == null)
		{
			return null;
		}
		
		IPipeTile<?, ?> pipe = ((BlockPipe<?, ?, ?>) block).getPipeTileEntity(tileEntity);
		if (pipe == null)
		{
			return null;
		}
		
		Pair<TextureAtlasSprite, Integer> textureColorPair = renderer.getParticleTexture(pipe);
		return textureColorPair.getRight();
	}
	
	public static TextureAtlasSprite getCableWireTexture()
	{
		return ((AccessorCableRenderer) CableRenderer.INSTANCE).dh$getWireTexture();
	}
	
	/**
	 * Since we don't know the blockPos, we return the fallback texture
	 * that GregTech uses in
	 * {@link ItemPipeRenderer#getParticleTexture(IPipeType, Material)}
	 * and
	 * {@link FluidPipeRenderer#getParticleTexture(IPipeType, Material)}.
	 */
	public static TextureAtlasSprite getFluidPipeTexture()
	{
		return Textures.PIPE_SIDE;
	}
	
	public static TextureAtlasSprite getItemPipeTexture()
	{
		return Textures.PIPE_SIDE;
	}
	
}