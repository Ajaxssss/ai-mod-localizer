package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;

/** 跨版本 ObjectSelectionList.Entry 适配（26.3/26.2/26.1.x 形态）。 */
public abstract class VersionObjectEntry<T extends VersionObjectEntry<T>> extends ObjectSelectionList.Entry<T> {
	protected abstract void renderEntry(AimlGraphics g, int mouseX, int mouseY, boolean hovered, float partialTick);
	@Override public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float partialTick) {
		renderEntry(new AimlGraphics(g), mouseX, mouseY, hovered, partialTick);
	}
}
