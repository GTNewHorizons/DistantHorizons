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

package com.seibel.distanthorizons.common.util;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiDebugRendering;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiRendererMode;
import com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftClientWrapper;
import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftClientWrapper;
import net.minecraft.client.Minecraft;

#if MC_VER <= MC_1_12_2
import org.lwjgl.input.Keyboard;
#else
import com.mojang.blaze3d.platform.InputConstants;
#endif

#if MC_VER <= MC_1_12_2
#elif MC_VER <= MC_26_2_0
import org.lwjgl.glfw.GLFW;
#endif

/** 
 * Handles DH's debug keybinds (F6, F7, F8 and F3+U).
 * Since key codes change between Minecraft versions this lives in common.
 */
public class DebugKeybindHandler
{
	private static final IMinecraftClientWrapper MC_CLIENT = SingletonInjector.INSTANCE.get(IMinecraftClientWrapper.class);
	
	#if MC_VER <= MC_1_12_2
	private static final int KEY_F6 = Keyboard.KEY_F6;
	private static final int KEY_F7 = Keyboard.KEY_F7;
	private static final int KEY_F8 = Keyboard.KEY_F8;
	private static final int KEY_F3 = Keyboard.KEY_F3;
	private static final int KEY_U = Keyboard.KEY_U;
	private static final int KEY_LEFT_SHIFT = Keyboard.KEY_LSHIFT;
	private static final int KEY_RIGHT_SHIFT = Keyboard.KEY_RSHIFT;
	#elif MC_VER <= MC_26_2_0
	private static final int KEY_F6 = GLFW.GLFW_KEY_F6;
	private static final int KEY_F7 = GLFW.GLFW_KEY_F7;
	private static final int KEY_F8 = GLFW.GLFW_KEY_F8;
	private static final int KEY_F3 = GLFW.GLFW_KEY_F3;
	private static final int KEY_U = GLFW.GLFW_KEY_U;
	private static final int KEY_LEFT_SHIFT = GLFW.GLFW_KEY_LEFT_SHIFT;
	private static final int KEY_RIGHT_SHIFT = GLFW.GLFW_KEY_RIGHT_SHIFT;
	#else
	// 26.3 uses SDL key codes instead of GLFW
	private static final int KEY_F6 = InputConstants.KEY_F6;
	private static final int KEY_F7 = InputConstants.KEY_F7;
	private static final int KEY_F8 = InputConstants.KEY_F8;
	private static final int KEY_F3 = InputConstants.KEY_F3;
	private static final int KEY_U = InputConstants.KEY_U;
	private static final int KEY_LEFT_SHIFT = InputConstants.KEY_LSHIFT;
	private static final int KEY_RIGHT_SHIFT = InputConstants.KEY_RSHIFT;
	#endif
	
	private static final int[] DEBUG_KEYS = { KEY_F6, KEY_F7, KEY_F8, KEY_U };
	private static final boolean[] wasDebugKeyDown = new boolean[DEBUG_KEYS.length];
	
	
	
	//==================//
	// key press events //
	//==================//
	//region
	
	/** @param keyCode Minecraft's key code for the key that was pressed */
	public static void onKeyPressed(int keyCode)
	{
		if (!Config.Client.Advanced.Debugging.enableDebugKeybindings.get())
		{
			return;
		}
		
		if (keyCode == KEY_F6)
		{
			Config.Client.Advanced.Debugging.rendererMode.set(EDhApiRendererMode.next(Config.Client.Advanced.Debugging.rendererMode.get()));
			MC_CLIENT.sendChatMessage("F6: Set rendering to " + Config.Client.Advanced.Debugging.rendererMode.get());
		}
		else if (keyCode == KEY_F7)
		{
			Config.Client.Advanced.Debugging.lodOnlyMode.set(!Config.Client.Advanced.Debugging.lodOnlyMode.get());
			MC_CLIENT.sendChatMessage("F7: Set LOD only mode to " + Config.Client.Advanced.Debugging.lodOnlyMode.get());
		}
		else if (keyCode == KEY_F8)
		{
			Config.Client.Advanced.Debugging.debugRenderingColors.set(EDhApiDebugRendering.next(Config.Client.Advanced.Debugging.debugRenderingColors.get()));
			MC_CLIENT.sendChatMessage("F8: Set debug mode to " + Config.Client.Advanced.Debugging.debugRenderingColors.get());
		}
		else if (keyCode == KEY_U && isKeyDown(KEY_F3) && !isScreenOpen())
		{
			// mirrors vanilla's F3+U frustum capture,
			// capturing and releasing are separate keys like vanilla, which also helps prevent DH from falling out of sync
			if (isKeyDown(KEY_LEFT_SHIFT) || isKeyDown(KEY_RIGHT_SHIFT))
			{
				ClientApi.RENDER_STATE.releaseCullingFrustum();
				MC_CLIENT.sendChatMessage("Shift+F3+U: Released LOD culling frustum");
			}
			else
			{
				ClientApi.RENDER_STATE.captureCullingFrustum();
				MC_CLIENT.sendChatMessage("F3+U: Captured LOD culling frustum");
			}
		}
	}
	
	//endregion
	
	
	
	//=============//
	// tick events //
	//=============//
	//region
	
	/** For loaders without a key press event (Fabric), checks the debug keys once per client tick */
	public static void checkDebugKeysEachTick()
	{
		// Don't check every tick if the debug keys setting is off
		if (!Config.Client.Advanced.Debugging.enableDebugKeybindings.get())
		{
			return;
		}

		// don't trigger while typing in a menu or text box
		boolean screenOpen = isScreenOpen();
		
		for (int i = 0; i < DEBUG_KEYS.length; i++)
		{
			boolean isDown = !screenOpen && isKeyDown(DEBUG_KEYS[i]);
			if (isDown && !wasDebugKeyDown[i])
			{
				onKeyPressed(DEBUG_KEYS[i]);
			}
			wasDebugKeyDown[i] = isDown;
		}
	}
	private static boolean isScreenOpen()
	{
		#if MC_VER <= MC_1_12_2
		return true;
		#elif MC_VER <= MC_26_1_2
		return Minecraft.getInstance().screen != null;
		#else
		return Minecraft.getInstance().gui.screen() != null;
		#endif
	}
	private static boolean isKeyDown(int keyCode)
	{
		#if MC_VER <= MC_1_12_2
		return false;
		#elif MC_VER <= MC_26_2_0
		return InputConstants.isKeyDown(MinecraftClientWrapper.INSTANCE.getGlfwWindowId(), keyCode);
		#else
		return InputConstants.isKeyDown(keyCode);
		#endif
	}
	
	//endregion
	
	
	
}
