package com.aimodlocalizer.client.version;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ObjectSelectionList;

import java.util.Collection;

/**
 * 跨版本 ObjectSelectionList 包装
 * （legacy 1.20.1 形态：6 参构造 (Minecraft, w, h, y0, y1, itemHeight) + updateSize(w, h, y0, y1)）。
 */
public abstract class AimlObjectSelectionList<E extends ObjectSelectionList.Entry<E>> extends ObjectSelectionList<E> {
	protected AimlObjectSelectionList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
		super(minecraft, width, height, y, height, itemHeight);
	}

	public final void replaceAll(Collection<E> entries) {
		replaceEntries(entries);
	}

	public final void updateLayout(int width, int height, int y) {
		updateSize(width, height, y, height);
	}
}
