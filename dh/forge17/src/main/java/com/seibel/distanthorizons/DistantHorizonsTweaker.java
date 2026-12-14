package com.seibel.distanthorizons;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.lang.reflect.Method;
import java.util.Map;

import com.seibel.distanthorizons.common.wrappers.gui.NativeDialogUtil;
import cpw.mods.fml.relauncher.CoreModManager;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;

/**
 * Entry coremod (referenced by the jar manifest's FMLCorePlugin). <br><br>
 *
 * This class must ONLY reference FML/launchwrapper/JDK types. If it references
 * UniMixins types (ie IEarlyMixinLoader) and UniMixins isn't installed,
 * FML would crash with a NoClassDefFoundError while loading this class
 * (FML's CoreModManager.loadCoreMod doesn't catch that error),
 * before we get a chance to tell the user what's wrong. <br><br>
 *
 * When UniMixins is present this registers {@link DistantHorizonsEarlyMixinLoader}
 * as an additional coremod, otherwise it shows a readable error.
 */
public class DistantHorizonsTweaker implements IFMLLoadingPlugin
{
	private static final String UNIMIXINS_LOADER_INTERFACE_NAME = "com.gtnewhorizon.gtnhmixins.IEarlyMixinLoader";
	
	/** true if UniMixins was found when FML constructed this coremod */
	private final boolean uniMixinsFoundAtConstruction;
	
	
	
	//=============//
	// constructor //
	//=============//
	//region
	
	public DistantHorizonsTweaker()
	{
		this.uniMixinsFoundAtConstruction = isClassPresent(UNIMIXINS_LOADER_INTERFACE_NAME);
		if (this.uniMixinsFoundAtConstruction)
		{
			registerEarlyMixinLoader();
		}
		
		// if UniMixins is missing don't crash yet,
		// coremod jars are added to the classpath one at a time during discovery,
		// so wait until injectData() (after discovery is finished) to report the problem
	}
	/**
	 * UniMixins only uses IEarlyMixinLoaders that are coremod instances,
	 * so ask FML to load our real mixin loader as a coremod too.
	 */
	private static void registerEarlyMixinLoader()
	{
		// Note: this class reference can't be a static field since it 
		// references UniMixins.
		// If it's loaded before UniMixins is confirmed to be present,
		// we'll throw a NoClassDefFoundError.
		String dhMixinLoaderClassName = DistantHorizonsEarlyMixinLoader.class.getName();
		
		
		try
		{
			File dhTweakerFile = null;
			try
			{
				dhTweakerFile = new File(DistantHorizonsTweaker.class.getProtectionDomain().getCodeSource().getLocation().toURI());
			}
			catch (Exception ignore) { /* location is only used for logging by FML */ }
			
			// use reflection to load our mixin core mod into Forge
			Method loadCoreMod = CoreModManager.class.getDeclaredMethod("loadCoreMod", LaunchClassLoader.class, String.class, File.class);
			loadCoreMod.setAccessible(true);
			Object wrapper = loadCoreMod.invoke(null, Launch.classLoader, dhMixinLoaderClassName, dhTweakerFile);
			if (wrapper == null)
			{
				throw new IllegalStateException("Distant Horizons: FML failed to load [" + dhMixinLoaderClassName + "], check the log for details.");
			}
		}
		catch (ReflectiveOperationException e)
		{
			throw new RuntimeException("Distant Horizons: Unable to register mixin loader [" + dhMixinLoaderClassName + "].", e);
		}
	}
	
	//endregion
	
	
	
	//===========//
	// overrides //
	//===========//
	//region
	
	@Override
	public void injectData(Map<String, Object> data)
	{
		if (this.uniMixinsFoundAtConstruction)
		{
			return;
		}
		
		
		String message;
		if (isClassPresent(UNIMIXINS_LOADER_INTERFACE_NAME))
		{
			// UniMixins exists, it was just discovered after Distant Horizons
			message = "Distant Horizons was loaded before UniMixins.\n\n"
					+ "Please make sure the UniMixins jar file name sorts before Distant Horizons\n"
					+ "(the official UniMixins jar name starts with a '+' for this reason).";
		}
		else
		{
			message = "Distant Horizons requires UniMixins (0.3.1 or newer) to run on Minecraft 1.7.10.\n\n"
					+ "Please install UniMixins.";
		}
		
		tryShowErrorDialog(message);
		// a readable exception so the crash report/log also explains the problem
		throw new IllegalStateException("Distant Horizons: " + message.replace("\n", " "));
	}
	private static void tryShowErrorDialog(String message)
	{
		if (GraphicsEnvironment.isHeadless())
		{
			return; // dedicated servers
		}
		
		try
		{
			NativeDialogUtil.showDialog("Distant Horizons - Missing Dependency", message, "ok", "error");
		}
		catch (Throwable ignore) { /* don't hide the real error if the dialog can't be shown */ }
	}
	
	//endregion
	
	
	
	//================//
	// helper methods //
	//================//
	//region
	
	private static boolean isClassPresent(String className)
	{
		// only look for the .class file, don't load or link anything
		String resourcePath = className.replace('.', '/') + ".class";
		ClassLoader loader = (Launch.classLoader != null) ? Launch.classLoader : DistantHorizonsTweaker.class.getClassLoader();
		return loader.getResource(resourcePath) != null;
	}
	
	//endregion
	
	
	
	//==================//
	// unused overrides //
	//==================//
	//region
	
	@Override
	public String[] getASMTransformerClass() { return new String[0]; }
	
	@Override
	public String getModContainerClass() { return null; }
	
	@Override
	public String getSetupClass() { return null; }
	
	@Override
	public String getAccessTransformerClass() { return null; }
	
	//endregion
	
	
	
}
