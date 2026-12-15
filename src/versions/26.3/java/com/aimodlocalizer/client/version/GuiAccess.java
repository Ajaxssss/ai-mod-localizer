package com.aimodlocalizer.client.version;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.client.gui.screens.Screen;

/** 跨版本 Minecraft 入口（26.4/26.3/26.2 形态：mc.gui.screen()/setScreen()/overlay()，Screenshot.grab）。 */
public final class GuiAccess {
	private GuiAccess() { }
	public static Screen screen(Minecraft mc) { return mc.gui.screen(); }
	public static void setScreen(Minecraft mc, Screen screen) { mc.gui.setScreen(screen); }
	public static Overlay overlay(Minecraft mc) { return mc.gui.overlay(); }
	public static boolean grabScreenshot(Minecraft mc) {
		try {
			Screenshot.grab(mc, false);
			return true;
		} catch (Throwable t) {
			return false;
		}
	}
}
