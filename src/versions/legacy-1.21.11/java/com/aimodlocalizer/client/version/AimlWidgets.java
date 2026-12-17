package com.aimodlocalizer.client.version;

import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.network.chat.Component;

import java.util.function.Function;
import java.util.function.Supplier;

/** 跨版本 CycleButton 构造（legacy 1.21.11 形态：无单参 builder，改为 {@code CycleButton.builder(formatter, Supplier)}）。 */
public final class AimlWidgets {
	private AimlWidgets() { }

	public static <T> CycleButton.Builder<T> cycleButtonBuilder(Function<T, Component> formatter, T initialValue) {
		Supplier<T> supplier = () -> initialValue;
		return CycleButton.builder(formatter, supplier);
	}
}
