package com.aimodlocalizer.client.version;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.client.gui.screens.Screen;

/**
 * 跨版本 Minecraft 入口（26.1.x 形态：mc.gui 无 screen()/setScreen()/overlay()，改用 mc.screen / mc.setScreen / mc.getOverlay；
 * Screenshot.grab 不存在 → 冒烟截图跳过并返回 false）。
 */
public final class GuiAccess {
	private GuiAccess() { }
	public static Screen screen(Minecraft mc) { return mc.screen; }
	public static void setScreen(Minecraft mc, Screen screen) { mc.setScreen(screen); }
	public static Overlay overlay(Minecraft mc) { return mc.getOverlay(); }
	public static boolean grabScreenshot(Minecraft mc) {
		return false; // 该版本无 Screenshot.grab(Minecraft, boolean)；冒烟支架仅跳过截图，不影响功能
	}
}
