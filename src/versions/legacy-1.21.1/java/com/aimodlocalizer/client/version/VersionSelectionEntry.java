package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;

/**
 * 跨版本 ContainerObjectSelectionList.Entry 适配（legacy 1.20.1/1.21.1 形态：
 * {@code render(GuiGraphics, index, top, left, width, height, mouseX, mouseY, hovered, partialTick)}）。
 * 保存当前行的内容区坐标，供 renderEntry 通过 getContentX/Y/Right() 读取。
 */
public abstract class VersionSelectionEntry<T extends VersionSelectionEntry<T>> extends ContainerObjectSelectionList.Entry<T> {
	private int contentX;
	private int contentY;
	private int contentRight;

	protected abstract void renderEntry(AimlGraphics g, int mouseX, int mouseY, boolean hovered, float partialTick);

	@Override
	public void render(GuiGraphics raw, int index, int top, int left, int width, int height,
			int mouseX, int mouseY, boolean hovered, float partialTick) {
		this.contentX = left;
		this.contentY = top;
		this.contentRight = left + width;
		renderEntry(new AimlGraphics(raw), mouseX, mouseY, hovered, partialTick);
	}

	public int getContentX() {
		return contentX;
	}

	public int getContentY() {
		return contentY;
	}

	public int getContentRight() {
		return contentRight;
	}
}
