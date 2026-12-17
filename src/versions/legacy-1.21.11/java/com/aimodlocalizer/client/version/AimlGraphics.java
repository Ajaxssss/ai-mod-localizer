package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * 跨版本 GUI 绘制门面（legacy 1.21.11 形态：包装 {@link GuiGraphics}）。
 * 把旧版绘制方法收敛为与 26.x 相同的统一签名，供公共 GUI 代码调用。
 */
public final class AimlGraphics {
	private final GuiGraphics raw;

	public AimlGraphics(GuiGraphics raw) {
		this.raw = raw;
	}

	/** 底层版本渲染对象（仅版本适配层 GuiCompat 等使用）。 */
	public GuiGraphics raw() {
		return raw;
	}

	public void text(Font font, String text, int x, int y, int color) {
		raw.drawString(font, text, x, y, color, false);
	}

	public void text(Font font, Component text, int x, int y, int color) {
		raw.drawString(font, text, x, y, color, false);
	}

	public void centeredText(Font font, Component text, int centerX, int y, int color) {
		raw.drawCenteredString(font, text, centerX, y, color);
	}

	public void fill(int x1, int y1, int x2, int y2, int color) {
		raw.fill(x1, y1, x2, y2, color);
	}

	public void enableScissor(int x1, int y1, int x2, int y2) {
		raw.enableScissor(x1, y1, x2, y2);
	}

	public void disableScissor() {
		raw.disableScissor();
	}
}
