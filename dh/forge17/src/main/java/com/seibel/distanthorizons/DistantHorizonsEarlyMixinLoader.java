package com.seibel.distanthorizons;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.IEarlyMixinLoader;
import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.seibel.distanthorizons.forge17.Mixins;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;

/**
 * Defines our mixins. <br><br>
 *
 * This class references UniMixins types directly, so it must only be loaded
 * after {@link DistantHorizonsTweaker} has confirmed UniMixins is present.
 * UniMixins only picks up {@link IEarlyMixinLoader}s that are registered coremod
 * instances, which is why this is registered as a second coremod instead of
 * being called by the tweaker.
 */
public class DistantHorizonsEarlyMixinLoader implements IEarlyMixinLoader, IFMLLoadingPlugin
{
	@Override
	public String getMixinConfig() { return "DistantHorizons.forge.mixins.json"; }

	@Override
	public List<String> getMixins(Set<String> loadedCoreMods) { return IMixins.getEarlyMixins(Mixins.class, loadedCoreMods); }

	@Override
	public String[] getASMTransformerClass() { return new String[0]; }

	@Override
	public String getModContainerClass() { return null; }

	@Override
	public String getSetupClass() { return null; }

	@Override
	public void injectData(Map<String, Object> data) { }

	@Override
	public String getAccessTransformerClass() { return null; }
	
	
	
}
