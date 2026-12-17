package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.network.chat.Component;

import java.util.function.Function;
import java.util.function.Supplier;

/** 跨版本 CycleButton 构造（26.x 形态：{@code CycleButton.builder(formatter, Supplier)}）。 */
public final class AimlWidgets {
	private AimlWidgets() { }

	public static <T> CycleButton.Builder<T> cycleButtonBuilder(Function<T, Component> formatter, T initialValue) {
		Supplier<T> supplier = () -> initialValue;
		return CycleButton.builder(formatter, supplier);
	}
}
