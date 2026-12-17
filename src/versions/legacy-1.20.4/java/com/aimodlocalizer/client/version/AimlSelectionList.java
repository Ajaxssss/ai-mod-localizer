package com.aimodlocalizer.client.version;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;

import java.util.Collection;

/**
 * 跨版本 ContainerObjectSelectionList 包装
 * （legacy 1.20.4 形态：5 参构造；AbstractSelectionList 无 updateSize/updateSizeAndPosition，
 * 布局更新用 setX(0) + setY(y) + setSize(width, height)）。
 */
public abstract class AimlSelectionList<E extends ContainerObjectSelectionList.Entry<E>> extends ContainerObjectSelectionList<E> {
	protected AimlSelectionList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
		// height 参数按整屏高度传入，层内换算为列表视口高度（列表从 y 到屏幕底部）
		super(minecraft, width, Math.max(1, height - y), y, itemHeight);
	}

	public final void replaceAll(Collection<E> entries) {
		replaceEntries(entries);
	}

	public final void updateLayout(int width, int height, int y) {
		// height 参数按整屏高度传入，层内换算为列表视口高度
		setX(0);
		setY(y);
		setSize(width, Math.max(1, height - y));
	}
}
