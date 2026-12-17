package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * 跨版本 GUI 绘制门面：把各版本底层渲染对象（26.x 为 {@link GuiGraphicsExtractor}）的绘制方法
 * 收敛为统一签名，供公共 GUI 代码调用；版本差异只在各档案的实现里处理。
 */
public final class AimlGraphics {
	private final GuiGraphicsExtractor raw;

	public AimlGraphics(GuiGraphicsExtractor raw) {
		this.raw = raw;
	}

	/** 底层版本渲染对象（仅版本适配层 GuiCompat 等使用）。 */
	public GuiGraphicsExtractor raw() {
		return raw;
	}

	public void text(Font font, String text, int x, int y, int color) {
		raw.text(font, text, x, y, color);
	}

	public void text(Font font, Component text, int x, int y, int color) {
		raw.text(font, text, x, y, color);
	}

	public void centeredText(Font font, Component text, int centerX, int y, int color) {
		raw.centeredText(font, text, centerX, y, color);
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
