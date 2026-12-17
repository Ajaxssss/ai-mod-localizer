package com.aimodlocalizer.client.version;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.client.gui.screens.Screen;

/** 跨版本 Minecraft 入口（legacy 1.20.1 形态：mc.screen / mc.setScreen() / mc.getOverlay()；无 Screenshot.grab 兼容入口）。 */
public final class GuiAccess {
	private GuiAccess() { }
	public static Screen screen(Minecraft mc) { return mc.screen; }
	public static void setScreen(Minecraft mc, Screen screen) { mc.setScreen(screen); }
	public static Overlay overlay(Minecraft mc) { return mc.getOverlay(); }
	public static boolean grabScreenshot(Minecraft mc) {
		return false; // 旧版无可用的无参 Screenshot.grab 入口，冒烟截屏降级为跳过
	}

	/**
	 * 版本兼容（冒烟用）：模拟按下 ESC。1.20.1 的 {@code Screen.keyPressed(keyCode, scanCode, modifiers)}
	 * 使用 GLFW 键码（ESC = 256）。
	 */
	public static boolean pressEscape(Screen screen) {
		return screen.keyPressed(256, 0, 0);
	}
}
