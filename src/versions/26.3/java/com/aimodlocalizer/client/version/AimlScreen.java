package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 跨版本 Screen 基类（26.3/26.2/26.1.x 形态：extractRenderState(GuiGraphicsExtractor, int mouseX, int mouseY, float partialTick)）。
 * 子类实现 renderContent(...)，把绘制逻辑与版本相关的渲染入口签名隔离。
 */
public abstract class AimlScreen extends Screen {
	protected AimlScreen(Component title) { super(title); }
	protected boolean renderWidgetsFirst() { return true; }
	protected void extractWidgets(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) { super.extractRenderState(g, mouseX, mouseY, partialTick); }
	@Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		if (renderWidgetsFirst()) { extractWidgets(g, mouseX, mouseY, partialTick); }
		renderContent(g, mouseX, mouseY, partialTick);
	}
	protected abstract void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);
}
