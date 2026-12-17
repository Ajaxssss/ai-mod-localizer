package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;

/**
 * 跨版本 ContainerObjectSelectionList.Entry 适配（legacy 1.21.9+ 形态：
 * {@code renderContent(GuiGraphics, mouseX, mouseY, hovered, partialTick)}）。
 * 1.21.9 起 Entry 原生提供 getContentX()/getContentY()/getContentRight()，此处不再自行保存坐标。
 */
public abstract class VersionSelectionEntry<T extends VersionSelectionEntry<T>> extends ContainerObjectSelectionList.Entry<T> {
	protected abstract void renderEntry(AimlGraphics g, int mouseX, int mouseY, boolean hovered, float partialTick);

	@Override
	public void renderContent(GuiGraphics raw, int mouseX, int mouseY, boolean hovered, float partialTick) {
		renderEntry(new AimlGraphics(raw), mouseX, mouseY, hovered, partialTick);
	}
}
