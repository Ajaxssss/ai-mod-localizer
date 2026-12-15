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

	/**
	 * 版本兼容（冒烟用）：模拟按下 ESC。26.4 的 {@code KeyEvent} 为 4 参 (key, keycode, modifiers, repeat)；
	 * {@code InputWithModifiers.isEscape()} 判 {@code input()==41}（InputConstants.KEY_ESCAPE，不是 GLFW 的 256）。
	 */
	public static boolean pressEscape(Screen screen) {
		return screen.keyPressed(new net.minecraft.client.input.KeyEvent(41, 41, 0, false));
	}
}
