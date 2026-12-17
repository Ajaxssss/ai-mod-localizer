package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.components.AbstractWidget;

/** 跨版本组件绘制（legacy 1.21.11 形态：AbstractWidget.render(g, mouseX, mouseY, partialTick)）。 */
public final class GuiCompat {
	private GuiCompat() { }
	public static void renderWidget(AbstractWidget widget, AimlGraphics g, int mouseX, int mouseY, float partialTick) {
		widget.render(g.raw(), mouseX, mouseY, partialTick);
	}
}
