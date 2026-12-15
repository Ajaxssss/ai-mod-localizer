package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.gui.AutomationOrchestrator;
import com.aimodlocalizer.gui.EffectiveTranslations;
import com.aimodlocalizer.gui.GuiState;
import com.aimodlocalizer.gui.ModDiffs;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 页面一：Mod 管理主界面（Phase 5）。
 *
 * <ul>
 *   <li>顶部导航：忽略名单 → 忽略管理页（M6/N5）、翻译任务、AI 设置（含自动化模式）、重新扫描（M1，后台线程 + 同一编排器）；</li>
 *   <li>列表：有效覆盖率、待译条数、真实「更新」结论（新 Mod / 有更新 +a ~m -r / 仅版本更新 / 上次未翻完 / 无更新 / 已忽略 / 本次跳过），
 *       行内「开始汉化（增量）/ 重新翻译 / 忽略或取消忽略 / 详情」；</li>
 *   <li>顶部信息行：扫描中显示「正在扫描 Mod…」；自动化通知（仅通知模式 / ASK 被抑制 / 仅版本变化轻提示）显示为横幅；</li>
 *   <li>扫描完成后 {@code tick()} 轮询最新扫描结果自动刷新列表（不抢当前屏，编排/弹窗由 {@link AimlGuiClient#runAutomation} 决定）。</li>
 * </ul>
 */
public class ModManagementScreen extends Screen {

	private final Screen parent;
	private ModSelectionList list;
	private ScanResult scanResult;
	private ScanResult lastBuiltScan;
	private final Map<String, ModDiffs.ModDiff> diffs = new HashMap<>();
	private final Map<String, EffectiveTranslations.ModEffective> effective = new HashMap<>();

	public ModManagementScreen(Screen parent) {
		super(Component.literal("AI Mod Localizer"));
		this.parent = parent;
		this.scanResult = AimlGuiClient.scanResult();
		refreshDerived();
	}

	private void refreshDerived() {
		diffs.clear();
		effective.clear();
		if (scanResult != null && scanResult.mods() != null) {
			effective.putAll(AimlGuiClient.effectiveMap(scanResult));
			for (ModInfo mod : scanResult.mods()) {
				if (mod != null) {
					diffs.put(mod.id(), AimlGuiClient.modDiffOf(mod));
				}
			}
		}
		lastBuiltScan = scanResult;
	}

	@Override
	protected void init() {
		int bw = 62;
		int bh = 20;
		int gap = 6;
		int top = 17;
		addRenderableWidget(Button.builder(Component.literal("忽略名单"), b -> openIgnoredList())
				.bounds(8, top, bw, bh).build());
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
	public void tick() {
		super.tick();
		if (AimlGuiClient.guiState().isScanning()) {
			return;
		}
		ScanResult latest = AimlGuiClient.scanResult();
		if (latest != null && latest != lastBuiltScan) {
			// 后台扫描完成（例如从别处触发）→ 刷新当前列表与缓存
			scanResult = latest;
			refreshDerived();
			rebuildList();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		GuiState st = AimlGuiClient.guiState();
		g.centeredText(font, title, width / 2, 4, 0xFFFFFFFF);

		// 顶部信息行：扫描中 / 自动化通知横幅 / 轻提示
		String info = "";
		int color = 0xFFAAAAAA;
		if (st.isScanning()) {
			info = "正在扫描 Mod…（后台线程，不卡界面）";
			color = 0xFF55FFFF;
		} else if (!st.notice().isEmpty()) {
			info = st.notice();
			color = 0xFFFFFF55;
		} else if (!st.message().isEmpty()) {
			info = st.message();
			color = st.isErrorMessage() ? 0xFFFF5555 : 0xFFFFFF55;
		}
		if (!info.isEmpty()) {
			g.centeredText(font, Component.literal(ModListEntry.trimWithEllipsis(font, info, Math.max(80, width - 24))),
					width / 2, 41, color);
		}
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

	public boolean isSessionSkipped(String modId) {
		return AimlGuiClient.orchestrator().isSessionSkipped(modId);
	}

	void startTranslate(ModInfo mod) {
		AimlGuiClient.guiState().clearNotice();
		AimlGuiClient.guiState().clearMessage();
		boolean started = AimlGuiClient.submitTranslation(mod, false);
		if (started) {
			AimlGuiClient.switchScreen(new TranslationTaskScreen(this));
		} else {
			// 保留失败原因消息（无待译条目/已有任务）直接进任务页
			minecraft.gui.setScreen(new TranslationTaskScreen(this));
		}
	}

	void retranslate(ModInfo mod) {
		AimlGuiClient.guiState().clearNotice();
		AimlGuiClient.guiState().clearMessage();
		boolean started = AimlGuiClient.submitTranslation(mod, true);
		if (started) {
			AimlGuiClient.switchScreen(new TranslationTaskScreen(this));
		} else {
			minecraft.gui.setScreen(new TranslationTaskScreen(this));
		}
	}

	/** M6：行内忽略按钮。已忽略 → 取消忽略；未忽略 → 三选一忽略动作屏。 */
	void onIgnoreButton(ModInfo mod) {
		if (AimlGuiClient.ignoreStore().isIgnored(mod.id())) {
			unignore(mod);
		} else {
			minecraft.gui.setScreen(new IgnoreChoiceScreen(this, mod));
		}
	}

	void unignore(ModInfo mod) {
		AimlGuiClient.ignoreStore().unignore(mod.id());
		AimlGuiClient.orchestrator().clearSessionSkipped(mod.id());
		AimlGuiClient.guiState().setMessage("已取消忽略 " + mod.name());
		diffs.put(mod.id(), AimlGuiClient.modDiffOf(mod));
		rebuildList();
	}

	void openDetail(ModInfo mod) {
		AimlGuiClient.switchScreen(new ModDetailScreen(this, mod, diffs.get(mod.id()), effective.get(mod.id())));
	}

	/** 某 Mod 的当前 diff 快照（供界面读取）。 */
	ModDiffs.ModDiff diffOf(ModInfo mod) {
		ModDiffs.ModDiff d = diffs.get(mod.id());
		return d != null ? d : AimlGuiClient.modDiffOf(mod);
	}

	// ------------------------------------------------------------------
	// 导航 / 扫描
	// ------------------------------------------------------------------

	private void openTaskScreen() {
		AimlGuiClient.guiState().clearNotice();
		AimlGuiClient.switchScreen(new TranslationTaskScreen(this));
	}

	private void openSettings() {
		AimlGuiClient.guiState().clearNotice();
		AimlGuiClient.switchScreen(new AISettingsScreen(this));
	}

	private void openIgnoredList() {
		AimlGuiClient.switchScreen(new IgnoredModsScreen(this));
	}

	private void rescan() {
		if (AimlGuiClient.guiState().isScanning()) {
			return; // 防重入：正在扫描时不重复提交
		}
		AimlGuiClient.guiState().clearNotice();
		AimlGuiClient.guiState().clearMessage();
		// M1/M6：手动「重新扫描」走同一自动化编排器（后台线程扫描 → 完成后按自动化模式分流；扫描完成 tick 自动刷新列表）
		AimlGuiClient.rescanAndRunAutomation();
	}

	private void rebuildList() {
		List<ModListEntry> entries = new ArrayList<>();
		if (scanResult != null && scanResult.mods() != null) {
			for (ModInfo mod : scanResult.mods()) {
				if (mod == null) {
					continue;
				}
				boolean ignored = isIgnored(mod.id());
				boolean skipped = isSessionSkipped(mod.id());
				EffectiveTranslations.ModEffective eff = effective.get(mod.id());
				double coverage = eff == null ? mod.coverage() : eff.coverage();
				int pending = eff == null ? mod.untranslatedKeyCount() : eff.pendingCount();
				entries.add(new ModListEntry(this, mod, diffs.get(mod.id()), ignored, skipped, coverage, pending));
			}
		}
		list.replaceEntries(entries);
	}

	private class ModSelectionList extends ContainerObjectSelectionList<ModListEntry> {
		ModSelectionList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
			super(minecraft, width, height, y, itemHeight);
		}

		/** 默认行宽仅 220，放不下「文字 + 右侧两列按钮」，放宽到窗口宽度减边距。 */
		@Override
		public int getRowWidth() {
			return Math.max(220, ModManagementScreen.this.width - 36);
		}
	}
}
