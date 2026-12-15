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
	/** 进入本界面时已存在的 Mod id 快照：只有后续「重新扫描」新出现的 Mod 才会弹三按钮询问屏（Y8）。 */
	private final Set<String> knownModIds = new HashSet<>();
	private ModSelectionList list;
	private ScanResult scanResult;
	private boolean scanning = false;

	public ModManagementScreen(Screen parent) {
		super(Component.literal("AI Mod Localizer"));
		this.parent = parent;
		this.scanResult = AimlGuiClient.scanResult();
		if (scanResult != null && scanResult.mods() != null) {
			for (ModInfo mod : scanResult.mods()) {
				knownModIds.add(mod.id());
			}
		}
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
			AimlGuiClient.switchScreen(parent);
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
		AimlGuiClient.guiState().clearMessage();
		boolean started = AimlGuiClient.submitTranslation(mod, false);
		// 失败（已有任务在跑/无可译条目）时保留 guiState 里的错误消息，直接进任务页即可看到原因；成功则切屏清旧消息
		if (started) {
			AimlGuiClient.switchScreen(new TranslationTaskScreen(this));
		} else {
			minecraft.gui.setScreen(new TranslationTaskScreen(this));
		}
	}

	void retranslate(ModInfo mod) {
		AimlGuiClient.guiState().clearMessage();
		boolean started = AimlGuiClient.submitTranslation(mod, true);
		if (started) {
			AimlGuiClient.switchScreen(new TranslationTaskScreen(this));
		} else {
			minecraft.gui.setScreen(new TranslationTaskScreen(this));
		}
	}

	void ignoreMod(ModInfo mod) {
		AimlGuiClient.ignoreStore().temporaryIgnore(mod.id());
		AimlGuiClient.guiState().setMessage("已忽略 " + mod.name() + "（本次会话）");
		rebuildList();
	}

	void openDetail(ModInfo mod) {
		AimlGuiClient.switchScreen(new ModDetailScreen(this, mod));
	}

	// ------------------------------------------------------------------
	// 导航 / 扫描
	// ------------------------------------------------------------------

	private void openTaskScreen() {
		AimlGuiClient.switchScreen(new TranslationTaskScreen(this));
	}

	private void openSettings() {
		AimlGuiClient.switchScreen(new AISettingsScreen(this));
	}

	private void rescan() {
		if (scanning) {
			return; // 防重入：上一次扫描尚未结束时不重复提交
		}
		scanning = true;
		AimlGuiClient.guiState().setMessage("正在重新扫描 Mod…");
		AimlGuiClient.rescanAsync(() -> {
			scanning = false;
			scanResult = AimlGuiClient.scanResult();
			// 扫描完成时用户可能已切到别的界面：不抢占当前屏，只更新缓存数据
			if (minecraft.gui.screen() != this) {
				return;
			}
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

	/**
	 * 扫描后检测「新增的未汉化 Mod」：只把本次扫描新出现（不在进入界面时的 knownModIds 快照里）、未汉化完成、
	 * 有英文键、未被忽略的 Mod 当作新增；单次最多提示 {@value #MAX_PROMPT_MODS} 个，避免首次重扫把全部未汉化 Mod 一起弹窗（Y8）。
	 */
	static final int MAX_PROMPT_MODS = 5;

	private void detectNewMods() {
		if (scanResult == null || scanResult.mods() == null) {
			return;
		}
		List<ModInfo> newly = new ArrayList<>();
		int skipped = 0;
		for (ModInfo mod : scanResult.mods()) {
			boolean isNew = !knownModIds.contains(mod.id());
			knownModIds.add(mod.id());
			if (!isNew) {
				continue;
			}
			if (mod.status() != TranslationStatus.COMPLETE
					&& mod.englishKeyCount() > 0
					&& !isIgnored(mod.id())) {
				if (newly.size() < MAX_PROMPT_MODS) {
					newly.add(mod);
				} else {
					skipped++;
				}
			}
		}
		if (!newly.isEmpty()) {
			minecraft.gui.setScreen(new NewModPromptScreen(this, newly, skipped));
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
