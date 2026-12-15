package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.gui.ModDiffs;
import com.aimodlocalizer.gui.ModDiffs.ModDiff;
import com.aimodlocalizer.gui.ModDiffs.State;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 5 三按钮询问屏（ASK 模式 / 手动扫描发现待处理 Mod 时弹出，或在 Mod 管理页内嵌打开）：
 * 「开始汉化」/「暂不处理」（P1：仅本次运行内存 sessionSkipped，不落盘，下次启动再问）/「永久忽略」（落盘）。
 *
 * <p>文案按新/更新切换：「发现未汉化 Mod」/「发现 Mod 有更新：新增 x / 修改 y / 删除 z，是否翻译变化部分？」；
 * 「开始汉化」一次性把整批 Mod 交给 {@link AimlGuiClient#submitTranslations(List, boolean)} 走增量顺序队列。</p>
 */
public class NewModPromptScreen extends Screen {

	private final Screen parent;
	private final List<ModDiff> diffs;
	private final int skippedCount;

	public NewModPromptScreen(Screen parent, List<ModDiff> diffs, int skippedCount) {
		super(Component.literal("发现未汉化 Mod"));
		this.parent = parent;
		this.diffs = diffs == null ? List.of() : List.copyOf(diffs);
		this.skippedCount = Math.max(0, skippedCount);
	}

	private boolean allNew() {
		return diffs.stream().allMatch(d -> d.state() == State.NEW);
	}

	@Override
	protected void init() {
		int cy = height / 2;
		int bw = 78;
		int bh = 20;
		int gap = 8;
		int x0 = (width - (bw * 3 + gap * 2)) / 2;
		// 按钮整体放在内容下方，随可用高度自适应
		int by = Math.min(height - 30, cy + 46);
		addRenderableWidget(Button.builder(Component.literal("开始汉化"), b -> startAll())
				.bounds(x0, by, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("暂不处理"), b -> skipThisSession())
				.bounds(x0 + bw + gap, by, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("永久忽略"), b -> ignoreAll())
				.bounds(x0 + (bw + gap) * 2, by, bw, bh).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		int maxW = Math.max(120, width - 32);
		int y = 24;
		int cy = height / 2;
		int top = Math.max(16, cy - 78);
		String heading = allNew() ? "发现未汉化 Mod" : "发现 Mod 有更新";
		g.centeredText(font, Component.literal(heading), width / 2, top, 0xFFFFFFFF);
		y = top + 16;
		if (!allNew()) {
			String sub = "有更新：新增/修改/删除见下列摘要，是否翻译变化部分？（未变条目与人工译文不会重译）";
			g.centeredText(font, Component.literal(ModListEntry.trimWithEllipsis(font, sub, maxW)), width / 2, y, 0xFFAAAAAA);
			y += 12;
		}
		int shown = 0;
		for (ModDiff d : diffs) {
			if (shown >= 6) {
				break;
			}
			String line = switch (d.state()) {
				case NEW -> d.modName() + "（新 Mod）";
				case UPDATED -> d.modName() + "：有更新 " + d.brief();
				case VERSION_ONLY -> d.modName() + "：仅版本更新（语言无变化）";
				case UP_TO_DATE -> d.modName() + "：无更新";
			};
			g.text(font, ModListEntry.trimWithEllipsis(font, line, maxW - 16), 16, y, d.state() == State.NEW ? 0xFFFFFFFF : 0xFFFFDD77);
			y += 12;
			shown++;
		}
		if (diffs.size() > shown || skippedCount > 0) {
			g.text(font, "... 等共 " + (diffs.size() + skippedCount) + " 个 Mod", 16, y, 0xFFAAAAAA);
		}

		String msg = AimlGuiClient.guiState().message();
		if (!msg.isEmpty()) {
			int color = AimlGuiClient.guiState().isErrorMessage() ? 0xFFFF5555 : 0xFFFFFF55;
			g.centeredText(font, Component.literal(ModListEntry.trimWithEllipsis(font, msg, maxW)), width / 2,
					Math.min(height - 44, cy + 24), color);
		}
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		goBack();
	}

	private void goBack() {
		if (parent != null) {
			AimlGuiClient.switchScreen(parent);
		} else {
			AimlGuiClient.switchScreen(new ModManagementScreen(null));
		}
	}

	private List<ModInfo> resolveMods() {
		Map<String, ModInfo> byId = new HashMap<>();
		ScanResult sr = AimlGuiClient.scanResult();
		if (sr != null && sr.mods() != null) {
			for (ModInfo m : sr.mods()) {
				if (m != null) {
					byId.put(m.id(), m);
				}
			}
		}
		List<ModInfo> out = new ArrayList<>();
		for (ModDiff d : diffs) {
			ModInfo m = byId.get(d.modId());
			if (m != null) {
				out.add(m);
			}
		}
		return out;
	}

	private void startAll() {
		AimlGuiClient.guiState().clearMessage();
		List<ModInfo> mods = resolveMods();
		boolean started = AimlGuiClient.submitTranslations(mods, false);
		if (started) {
			AimlGuiClient.switchScreen(new TranslationTaskScreen(parent));
		} else if (AimlGuiClient.isTranslationActive()) {
			// 已有任务在跑：保留错误消息并直接进任务页查看
			minecraft.gui.setScreen(new TranslationTaskScreen(parent));
		}
		// 其余失败（没有待译条目）：留在本屏显示 guiState 消息
	}

	private void skipThisSession() {
		// P1：本次运行内跳过（内存，不落盘），下次启动再问
		Set<String> ids = new LinkedHashSet<>();
		for (ModDiff d : diffs) {
			AimlGuiClient.orchestrator().skipSession(d.modId());
			ids.add(d.modId());
		}
		goBack();
		AimlGuiClient.guiState().setMessage("已暂时跳过 " + ids.size() + " 个 Mod（仅本次运行；下次启动会再次询问）");
	}

	private void ignoreAll() {
		Set<String> ids = new LinkedHashSet<>();
		for (ModDiff d : diffs) {
			AimlGuiClient.orchestrator().clearSessionSkipped(d.modId());
			ids.add(d.modId());
		}
		AimlGuiClient.ignoreStore().permanentIgnore(ids);
		goBack();
		AimlGuiClient.guiState().setMessage("已永久忽略 " + ids.size() + " 个 Mod（可在「忽略名单」取消或重新检查）");
	}
}
