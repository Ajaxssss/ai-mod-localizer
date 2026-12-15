package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import com.aimodlocalizer.scanner.model.TranslationStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 页面一：Mod 管理主界面。顶部导航（翻译任务 / AI 设置 / 重新扫描）+ 可滚动 Mod 列表
 * （每行内嵌开始汉化 / 重新翻译 / 忽略 / 详情）。数据复用 Phase 1 扫描结果。
 */
public class ModManagementScreen extends Screen {

	private final Screen parent;
	private final Set<String> promptedMods = new HashSet<>();
	private ModSelectionList list;
	private ScanResult scanResult;

	public ModManagementScreen(Screen parent) {
		super(Component.literal("AI Mod Localizer"));
		this.parent = parent;
		this.scanResult = AimlGuiClient.scanResult();
	}

	@Override
	protected void init() {
		int bw = 62;
		int bh = 20;
		int gap = 6;
		int top = 30;
		addRenderableWidget(Button.builder(Component.literal("翻译任务"), b -> openTaskScreen())
				.bounds(width - (bw * 3 + gap * 2) - 8, top, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("AI 设置"), b -> openSettings())
				.bounds(width - (bw * 2 + gap) - 8, top, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("重新扫描"), b -> rescan())
				.bounds(width - bw - 8, top, bw, bh).build());

		this.list = new ModSelectionList(minecraft, width, height, 54, 40);
		rebuildList();
		addRenderableWidget(list);
	}

	@Override
	protected void repositionElements() {
		if (list != null) {
			list.updateSizeAndPosition(width, height, 54, height);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		if (parent != null) {
			minecraft.gui.setScreen(parent);
		} else {
			super.onClose();
		}
	}

	// ------------------------------------------------------------------
	// 供 ModListEntry 调用
	// ------------------------------------------------------------------

	public boolean isIgnored(String modId) {
		return AimlGuiClient.ignoreStore().isIgnored(modId);
	}

	void startTranslate(ModInfo mod) {
		AimlGuiClient.submitTranslation(mod, false);
		minecraft.gui.setScreen(new TranslationTaskScreen(this));
	}

	void retranslate(ModInfo mod) {
		AimlGuiClient.submitTranslation(mod, true);
		minecraft.gui.setScreen(new TranslationTaskScreen(this));
	}

	void ignoreMod(ModInfo mod) {
		AimlGuiClient.ignoreStore().temporaryIgnore(mod.id());
		rebuildList();
	}

	void openDetail(ModInfo mod) {
		minecraft.gui.setScreen(new ModDetailScreen(this, mod));
	}

	// ------------------------------------------------------------------
	// 导航 / 扫描
	// ------------------------------------------------------------------

	private void openTaskScreen() {
		minecraft.gui.setScreen(new TranslationTaskScreen(this));
	}

	private void openSettings() {
		minecraft.gui.setScreen(new AISettingsScreen(this));
	}

	private void rescan() {
		AimlGuiClient.rescanAsync(() -> {
			scanResult = AimlGuiClient.scanResult();
			rebuildList();
			detectNewMods();
		});
	}

	private void rebuildList() {
		List<ModListEntry> entries = new ArrayList<>();
		if (scanResult != null && scanResult.mods() != null) {
			for (ModInfo mod : scanResult.mods()) {
				entries.add(new ModListEntry(this, mod));
			}
		}
		list.replaceEntries(entries);
	}

	/** 扫描后检测「新增的未汉化 Mod」（本次出现、未汉化、未被忽略、未提示过），弹三按钮询问屏。 */
	private void detectNewMods() {
		if (scanResult == null || scanResult.mods() == null) {
			return;
		}
		List<ModInfo> newly = new ArrayList<>();
		for (ModInfo mod : scanResult.mods()) {
			if (mod.status() != TranslationStatus.COMPLETE
					&& mod.englishKeyCount() > 0
					&& !isIgnored(mod.id())
					&& !promptedMods.contains(mod.id())) {
				promptedMods.add(mod.id());
				newly.add(mod);
			}
		}
		if (!newly.isEmpty()) {
			minecraft.gui.setScreen(new NewModPromptScreen(this, newly));
		}
	}

	private class ModSelectionList extends ContainerObjectSelectionList<ModListEntry> {
		ModSelectionList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
			super(minecraft, width, height, y, itemHeight);
		}

		/** 默认行宽仅 220，放不下「文字 + 右侧两列按钮」，这里放宽到窗口宽度减边距，文字区与按钮区不再重叠。 */
		@Override
		public int getRowWidth() {
			return Math.max(220, ModManagementScreen.this.width - 36);
		}
	}
}
