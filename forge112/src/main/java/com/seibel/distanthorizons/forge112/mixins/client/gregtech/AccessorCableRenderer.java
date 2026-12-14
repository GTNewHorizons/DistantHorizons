package com.seibel.distanthorizons.forge112.mixins.client.gregtech;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "gregtech.client.renderer.pipe.CableRenderer", remap = false)
public interface AccessorCableRenderer
{
	@Accessor("wireTexture")
	TextureAtlasSprite dh$getWireTexture();
}