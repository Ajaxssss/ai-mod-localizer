package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.scanner.model.ModInfo;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 三按钮询问屏（扫描后出现新增未汉化 Mod 时弹出）：开始汉化 / 暂不处理 / 永久忽略。
 * 内置 ConfirmScreen 只有两按钮，故自定义三按钮。
 */
public class NewModPromptScreen extends Screen {

	private final ModManagementScreen parent;
	private final List<ModInfo> mods;
	private final List<String> modNames;

	public NewModPromptScreen(ModManagementScreen parent, List<ModInfo> mods) {
		super(Component.literal("发现未汉化 Mod"));
		this.parent = parent;
		this.mods = List.copyOf(mods);
		this.modNames = mods.stream().map(ModInfo::name).toList();
	}

	@Override
	protected void init() {
		int cy = height / 2;
		int bw = 70;
		int bh = 20;
		int gap = 8;
		int x0 = (width - (bw * 3 + gap * 2)) / 2;
		addRenderableWidget(Button.builder(Component.literal("开始汉化"), b -> startAll())
				.bounds(x0, cy + 20, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("暂不处理"), b -> minecraft.gui.setScreen(parent))
				.bounds(x0 + bw + gap, cy + 20, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("永久忽略"), b -> ignoreAll())
				.bounds(x0 + (bw + gap) * 2, cy + 20, bw, bh).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		int cy = height / 2;
		g.centeredText(font, title, width / 2, cy - 40, 0xFFFFFFFF);
		String names = String.join("、", modNames);
		g.textWithWordWrap(font, Component.literal(names), width / 2 - 120, cy - 18, 240, 0xFFAAAAAA);
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	private void startAll() {
		for (ModInfo mod : mods) {
			AimlGuiClient.submitTranslation(mod, false);
		}
		minecraft.gui.setScreen(new TranslationTaskScreen(parent));
	}

	private void ignoreAll() {
		Set<String> ids = mods.stream().map(ModInfo::id).collect(Collectors.toSet());
		AimlGuiClient.ignoreStore().permanentIgnore(ids);
		minecraft.gui.setScreen(parent);
	}
}
