package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;

/**
 * 跨版本 ContainerObjectSelectionList.Entry 适配
 * （26.3/26.2/26.1.x 形态：extractContent(GuiGraphicsExtractor, int mouseX, int mouseY, boolean hovered, float partialTick)）。
 */
public abstract class VersionSelectionEntry<T extends VersionSelectionEntry<T>> extends ContainerObjectSelectionList.Entry<T> {
	protected abstract void renderEntry(AimlGraphics g, int mouseX, int mouseY, boolean hovered, float partialTick);
	@Override public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float partialTick) {
		renderEntry(new AimlGraphics(g), mouseX, mouseY, hovered, partialTick);
	}
}
