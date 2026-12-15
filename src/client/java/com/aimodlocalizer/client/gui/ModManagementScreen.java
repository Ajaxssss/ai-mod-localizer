package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.client.version.GuiAccess;

import com.aimodlocalizer.gui.AutomationOrchestrator;
import com.aimodlocalizer.gui.EffectiveTranslations;
import com.aimodlocalizer.gui.GuiState;
import com.aimodlocalizer.gui.ModDiffs;
import com.aimodlocalizer.gui.ScanAnalysis;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import com.aimodlocalizer.client.version.AimlScreen;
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
public class ModManagementScreen extends AimlScreen {

	private final Screen parent;
	private ModSelectionList list;
	private ScanResult scanResult;
	private ScanAnalysis lastAnalysis;

	public ModManagementScreen(Screen parent) {
		super(Component.literal("AI Mod Localizer"));
		this.parent = parent;
		// Y4：本界面只读 AimlGuiClient 后台预计算的缓存（ScanAnalysis），渲染线程不读文件/不算哈希
		this.scanResult = AimlGuiClient.scanResult();
		this.lastAnalysis = AimlGuiClient.currentAnalysis();
	}

	/** 扫描/自动化在后台完成并应用后由客户端调用（或 tick 发现缓存变化时）：仅用缓存刷新列表。 */
	public void refreshFromClient() {
		this.scanResult = AimlGuiClient.scanResult();
		this.lastAnalysis = AimlGuiClient.currentAnalysis();
		if (list != null) {
			rebuildList();
		}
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

	/**
	 * 窗口缩放 / 从其它屏「返回」时由 {@code Screen.init(width,height)} 调用（已初始化过的屏走本方法而非 init）。
	 *
	 * <p>26.4 注意：{@code AbstractSelectionList.updateSizeAndPosition(width, height, y)} 是 3 参重载（内部转 4 参 (w,h,0,y)）；
	 * 绝不能写成 4 参 {@code (width, height, 54, height)}——那会被解释为 {@code (width, height, x, y)} → {@code setPosition(54, height)}
	 * 把列表移到屏幕底部之外，返回后列表不可见。顶栏 4 个按钮按新宽度同步重新定位。</p>
	 */
	@Override
	protected void repositionElements() {
		if (list != null) {
			list.updateSizeAndPosition(width, height, 54);
		}
		// 顶栏按钮与 init() 中保持同样的锚点（左侧 1 个固定 x=8，右侧 3 个按 width 右对齐）
		int bw = 62;
		int bh = 20;
		int gap = 6;
		int top = 17;
		int[] xs = {8, width - (bw * 3 + gap * 2) - 8, width - (bw * 2 + gap) - 8, width - bw - 8};
		int idx = 0;
		for (var child : children()) {
			if (child instanceof Button b && idx < xs.length && b.getY() == top) {
				b.setX(xs[idx]);
				b.setWidth(bw);
				b.setHeight(bh);
				idx++;
			}
		}
	}

	@Override
	public void tick() {
		super.tick();
		if (AimlGuiClient.guiState().isScanning()) {
			return;
		}
		ScanAnalysis latest = AimlGuiClient.currentAnalysis();
		if (latest != null && latest != lastAnalysis) {
			// 后台扫描/评估完成（例如从别处触发）→ 仅用新缓存刷新列表
			lastAnalysis = latest;
			scanResult = latest.scan();
			rebuildList();
		}
	}

	@Override
	protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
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
			GuiAccess.setScreen(minecraft, new TranslationTaskScreen(this));
		}
	}

	void retranslate(ModInfo mod) {
		AimlGuiClient.guiState().clearNotice();
		AimlGuiClient.guiState().clearMessage();
		boolean started = AimlGuiClient.submitTranslation(mod, true);
		if (started) {
			AimlGuiClient.switchScreen(new TranslationTaskScreen(this));
		} else {
			GuiAccess.setScreen(minecraft, new TranslationTaskScreen(this));
		}
	}

	/** M6：行内忽略按钮。已忽略 → 取消忽略；未忽略 → 三选一忽略动作屏。 */
	void onIgnoreButton(ModInfo mod) {
		if (AimlGuiClient.ignoreStore().isIgnored(mod.id())) {
			unignore(mod);
		} else {
			GuiAccess.setScreen(minecraft, new IgnoreChoiceScreen(this, mod));
		}
	}

	void unignore(ModInfo mod) {
		AimlGuiClient.ignoreStore().unignore(mod.id());
		AimlGuiClient.orchestrator().clearSessionSkipped(mod.id());
		AimlGuiClient.guiState().setMessage("已取消忽略 " + mod.name());
		rebuildList();
	}

	void openDetail(ModInfo mod) {
		ScanAnalysis a = AimlGuiClient.currentAnalysis();
		AimlGuiClient.switchScreen(new ModDetailScreen(this, mod,
				a == null ? null : a.diff(mod), a == null ? null : a.effective(mod)));
	}

	/** 某 Mod 的当前 diff 快照（仅读后台缓存；无缓存返回 null，由调用方兜底）。 */
	ModDiffs.ModDiff diffOf(ModInfo mod) {
		ScanAnalysis a = lastAnalysis != null ? lastAnalysis : AimlGuiClient.currentAnalysis();
		return a == null ? null : a.diff(mod);
	}

	/** 冒烟/诊断用：窗口可见区域内（列表顶 ≤ 屏幕中部且列表 y 合理）当前可见的列表行数（0 表示列表被移出屏幕或为空）。 */
	public int countVisibleListRows() {
		if (list == null) {
			return 0;
		}
		int total = list.children().size();
		if (total == 0) {
			return 0;
		}
		int rows = 0;
		for (ModListEntry e : list.children()) {
			if (e != null && e.getContentY() >= 0 && e.getContentY() < height) {
				rows++;
			}
		}
		return rows;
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
		ScanAnalysis a = lastAnalysis != null ? lastAnalysis : AimlGuiClient.currentAnalysis();
		if (scanResult != null && scanResult.mods() != null) {
			for (ModInfo mod : scanResult.mods()) {
				if (mod == null) {
					continue;
				}
				boolean ignored = isIgnored(mod.id());
				boolean skipped = isSessionSkipped(mod.id());
				ScanAnalysis.ModAnalysis ma = a == null ? null : a.of(mod.id());
				ModDiffs.ModDiff diff = ma == null ? null : ma.diff();
				EffectiveTranslations.ModEffective eff = ma == null ? null : ma.effective();
				double coverage = eff == null ? mod.coverage() : eff.coverage();
				int pending = eff == null ? mod.untranslatedKeyCount() : eff.pendingCount();
				entries.add(new ModListEntry(this, mod, diff, ignored, skipped, coverage, pending));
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
