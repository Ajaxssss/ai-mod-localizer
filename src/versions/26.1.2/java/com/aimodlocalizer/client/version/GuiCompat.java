package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;

/** 跨版本组件绘制（26.3/26.2/26.1.x 形态：AbstractWidget.extractRenderState(g, mouseX, mouseY, partialTick)）。 */
public final class GuiCompat {
	private GuiCompat() { }
	public static void renderWidget(AbstractWidget widget, GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		widget.extractRenderState(g, mouseX, mouseY, partialTick);
	}
}
