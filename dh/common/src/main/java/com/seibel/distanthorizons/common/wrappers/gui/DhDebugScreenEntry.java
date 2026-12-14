package com.seibel.distanthorizons.common.wrappers.gui;

#if MC_VER < MC_1_21_9
// not supported for older MC versions
#else

import com.seibel.distanthorizons.core.logging.f3.F3Screen;
import com.seibel.distanthorizons.coreapi.ModInfo;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

#if MC_VER <= MC_1_21_10
import net.minecraft.resources.ResourceLocation;
#else
import net.minecraft.resources.Identifier;
#endif

#if MC_VER > MC_26_3_0
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.gui.components.debug.DebugGroup;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
#endif

#endif

#if MC_VER < MC_1_21_9
// not supported for older MC versions
public class DhDebugScreenEntry
{}
#else
public class DhDebugScreenEntry implements net.minecraft.client.gui.components.debug.DebugScreenEntry
{
	#if MC_VER > MC_26_3_0
	/**
	 * MC 26.4 removed {@link DebugScreenDisplayer}'s <code>addLine</code>, all lines must now be in a group. <br>
	 * {@link DebugGroup}'s constructor is protected, hence the anonymous subclass.
	 */
	private static final DebugGroup DH_DEBUG_GROUP = new DebugGroup(Component.literal(ModInfo.READABLE_NAME), OptionalInt.empty(), Optional.empty()) {};
	#endif

	public static void register()
	{
		#if MC_VER <= MC_1_21_11
		// This method is private, so its access will need to be widened
		DebugScreenEntries.register(
				// The id, this will be displayed on the options screen
				#if MC_VER <= MC_1_21_10
				ResourceLocation.fromNamespaceAndPath(ModInfo.RESOURCE_NAMESPACE, "distant_horizons"),
				#else
				"distant_horizons",
				#endif	
				
				// The screen entry
				new DhDebugScreenEntry()
		);
		#elif MC_VER <= MC_1_21_11
		DebugScreenEntries.allEntries().put(
			// The id, this will be displayed on the options screen
			Identifier.fromNamespaceAndPath(ModInfo.RESOURCE_NAMESPACE, "distant_horizons"),

			// The screen entry
			new DhDebugScreenEntry()
		);
		#elif MC_VER <= MC_26_3_0
		DebugScreenEntries.register(
			// The id, this will be displayed on the options screen
			ModInfo.RESOURCE_NAMESPACE,

			// The screen entry
			new DhDebugScreenEntry()
		);
		#else
		// MC 26.4 moved debug entries into a client registry.
		// Fabric delays freezing it until after mod initialization, so this works there.
		// NeoForge freezes it earlier, so NeoforgeMain registers via RegisterEvent instead.
		Registry.register(
			BuiltInClientRegistries.DEBUG_SCREEN_ENTRY,
			// The id, this will be displayed on the options screen
			Identifier.fromNamespaceAndPath(ModInfo.RESOURCE_NAMESPACE, "distant_horizons"),

			// The screen entry
			new DhDebugScreenEntry()
		);
		#endif
	}
	
	
	@Override
	public void display(@NotNull DebugScreenDisplayer displayer, @Nullable Level level, @Nullable LevelChunk clientChunk, @Nullable LevelChunk serverChunk)
	{
		List<String> messageList = new ArrayList<>();
		F3Screen.addStringToDisplay(messageList);
		
		#if MC_VER <= MC_26_3_0
		for (String message : messageList)
		{
			displayer.addLine(message);
		}
		#else
		displayer.addToGroup(DH_DEBUG_GROUP, messageList);
		#endif
		
		//region
		
		//// The following will display like so if it is the only entry on the screen:
		//// First left!                                                First Right!
		//// 
		//// Hello world!                                               Random text!
		//// Lorem ipsum.
		////                                                            I am another group!
		//// I am one group                                             This will appear after with no line breaks!
		//// All in a row
		//// Provided in a list.
		////
		//
		//displayer.addLine("Hello world!");
		//displayer.addLine("Lorem ipsum.");
		//displayer.addLine("Random text!");
		//
		//// These will be displayed first
		//displayer.addPriorityLine("First left!");
		//displayer.addPriorityLine("First right!");
		//
		//// These will be grouped separately based on the key
		//displayer.addToGroup(GROUP_ONE, List.of(
		//		"I am one group",
		//		"All in a row",
		//		"Provided in a list."
		//));
		//
		//displayer.addToGroup(GROUP_TWO, "I am another group!");
		//displayer.addToGroup(GROUP_TWO, "This will appear after with no line breaks!");
		
		//endregion
	}
	
	@Override
	public boolean isAllowed(boolean reducedDebugInfo)
	{
		// Always show regardless of accessibility option
		return true;
	}
	
	
	
}
#endif
