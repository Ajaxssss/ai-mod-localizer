package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 跨版本 Screen 基类（26.4 形态：extractRenderState(GuiGraphicsExtractor)）。
 * 子类实现 renderContent(...)，把绘制逻辑与版本相关的渲染入口签名隔离。
 */
public abstract class AimlScreen extends Screen {
	protected AimlScreen(Component title) { super(title); }
	protected boolean renderWidgetsFirst() { return true; }
	protected void extractWidgets(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) { super.extractRenderState(g); }
	@Override public void extractRenderState(GuiGraphicsExtractor g) {
		if (renderWidgetsFirst()) { extractWidgets(g, 0, 0, 0.0f); }
		renderContent(g, 0, 0, 0.0f);
	}
	protected abstract void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);
}
