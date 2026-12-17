package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.network.chat.Component;

import java.util.function.Function;

/** 跨版本 CycleButton 构造（legacy 1.20.1/1.21.1 形态：{@code CycleButton.builder(formatter).withInitialValue(v)}）。 */
public final class AimlWidgets {
	private AimlWidgets() { }

	public static <T> CycleButton.Builder<T> cycleButtonBuilder(Function<T, Component> formatter, T initialValue) {
		return CycleButton.<T>builder(formatter).withInitialValue(initialValue);
	}
}
