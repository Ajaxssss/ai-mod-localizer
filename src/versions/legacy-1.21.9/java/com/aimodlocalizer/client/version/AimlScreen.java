package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 跨版本 Screen 基类（1.21.9 形态：render(GuiGraphics, mouseX, mouseY, partialTick)，
 * renderBackground 带 4 参，mouseScrolled 带 scrollX/scrollY 4 参）。
 * 子类实现 renderContent(...)，把绘制逻辑与版本相关的渲染入口签名隔离。
 */
public abstract class AimlScreen extends Screen {
	protected AimlScreen(Component title) { super(title); }
	protected boolean renderWidgetsFirst() { return true; }

	/** 渲染本屏所有可渲染子组件（Screen.children() 包含 Renderable 组件）。 */
	protected void extractWidgets(AimlGraphics g, int mouseX, int mouseY, float partialTick) {
		for (var child : this.children()) {
			if (child instanceof Renderable renderable) {
				renderable.render(g.raw(), mouseX, mouseY, partialTick);
			}
		}
	}

	@Override
	public void render(GuiGraphics raw, int mouseX, int mouseY, float partialTick) {
		AimlGraphics g = new AimlGraphics(raw);
		if (renderWidgetsFirst()) {
			super.render(raw, mouseX, mouseY, partialTick);
		} else {
			renderBackground(raw, mouseX, mouseY, partialTick);
		}
		renderContent(g, mouseX, mouseY, partialTick);
	}

	protected abstract void renderContent(AimlGraphics g, int mouseX, int mouseY, float partialTick);

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (onScroll(mouseX, mouseY, scrollY)) {
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	protected boolean onScroll(double mouseX, double mouseY, double scrollY) { return false; }
}
