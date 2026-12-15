package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.client.version.GuiAccess;

import com.aimodlocalizer.client.version.VersionObjectEntry;
import com.aimodlocalizer.gui.EffectiveTranslations;
import com.aimodlocalizer.gui.EffectiveTranslations.ModEffective;
import com.aimodlocalizer.gui.EffectiveTranslations.NsEffective;
import com.aimodlocalizer.gui.ModDiffs;
import com.aimodlocalizer.gui.ModDiffs.ModDiff;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import com.aimodlocalizer.client.version.AimlScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Mod 详情页（Phase 5）：真实更新结论（新增/修改/删除摘要）、有效覆盖率（叠加人工 zh_cn.json 与机译 zh_cn.ai.json）、
 * 各命名空间有效覆盖率与待译键样例；失效机译（待清理）/失效人工译文（只提示不删）/人工译文可能过时（英文已更新但人工保留）提示。
 *
 * <p>操作按钮：「重新检查」（P4：只重跑扫描+评估，<b>不解除忽略</b>）、「忽略 / 取消忽略」、返回。</p>
 */
public class ModDetailScreen extends AimlScreen {

	private final Screen parent;
	private final ModInfo mod;
	private final ModDiff diff;
	private final ModEffective eff;
	private DetailList list;

	public ModDetailScreen(Screen parent, ModInfo mod) {
		this(parent, mod, AimlGuiClient.modDiffOf(mod), AimlGuiClient.effectiveOf(mod));
	}

	public ModDetailScreen(Screen parent, ModInfo mod, ModDiff diff, ModEffective eff) {
		super(Component.literal("Mod 详情"));
		this.parent = parent;
		this.mod = mod;
		this.diff = diff == null ? AimlGuiClient.modDiffOf(mod) : diff;
		this.eff = eff == null ? EffectiveTranslations.fromJarOnly(mod) : eff;
	}

	@Override
	protected void init() {
		int bh = 20;
		int bw = 72;
		addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
				.bounds(width - 60, 6, 52, bh).build());
		boolean ignored = AimlGuiClient.ignoreStore().isIgnored(mod.id());
		addRenderableWidget(Button.builder(Component.literal(ignored ? "取消忽略" : "忽略"), b -> toggleIgnore())
				.bounds(width - 60 - 6 - bw, 6, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("重新检查"), b -> recheck())
				.bounds(width - 60 - 6 - bw - 6 - bw, 6, bw, bh).build());
		this.list = new DetailList(minecraft, width, height, 30, 11);
		this.list.replaceEntries(buildEntries());
		addRenderableWidget(list);
	}

	/**
	 * 窗口缩放时重新布局。26.4 的 {@code AbstractSelectionList.updateSizeAndPosition(width, height, y)} 必须用 3 参重载；
	 * 旧代码的 4 参 {@code (width, height, 30, height)} 会被当成 {@code (w,h,x=30,y=height)} 把列表移到屏幕外（返回/缩放后不可见）。
	 * 顶部 3 个按钮按新宽度右对齐重排（与 init() 同样的锚点）。
	 */
	@Override
	protected void repositionElements() {
		if (list != null) {
			list.updateSizeAndPosition(width, height, 30);
		}
		int bh = 20;
		int bw = 72;
		int right = width - 60;
		int recheck = right - 6 - bw;
		int ignore = recheck - 6 - bw;
		int idx = 0;
		for (var child : children()) {
			if (child instanceof Button b && b.getY() == 6) {
				b.setX(idx == 0 ? right : (idx == 1 ? ignore : recheck));
				b.setWidth(idx == 0 ? 52 : bw);
				b.setHeight(bh);
				idx++;
			}
		}
	}

	@Override
	protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		g.text(font, title, 12, 11, 0xFFFFFFFF); // 左对齐：避免与右侧「重新检查/忽略/返回」按钮在小窗口重叠
		String msg = AimlGuiClient.guiState().message();
		if (!msg.isEmpty()) {
			g.centeredText(font, Component.literal(ModListEntry.trimWithEllipsis(font, msg, Math.max(80, width - 24))),
					width / 2, height - 11, AimlGuiClient.guiState().isErrorMessage() ? 0xFFFF5555 : 0xFFFFFF55);
		}
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		AimlGuiClient.switchScreen(parent);
	}

	private void recheck() {
		// P4/Y6：先显示「正在重新检查…」，后台重扫+评估完成后回调用最新缓存重建本详情页并显示完成提示（不解除忽略）
		AimlGuiClient.rescanAndRunAutomation("正在重新检查 " + mod.name() + "…", () -> {
			Minecraft mc = Minecraft.getInstance();
			if (GuiAccess.screen(mc) == this) {
				GuiAccess.setScreen(mc, new ModDetailScreen(parent, mod));
				AimlGuiClient.guiState().setMessage("重新检查完成 " + mod.name() + "（不解除忽略状态）");
			}
		});
	}

	private void toggleIgnore() {
		boolean ignored = AimlGuiClient.ignoreStore().isIgnored(mod.id());
		if (ignored) {
			AimlGuiClient.ignoreStore().unignore(mod.id());
			AimlGuiClient.orchestrator().clearSessionSkipped(mod.id());
		} else {
			AimlGuiClient.orchestrator().clearSessionSkipped(mod.id());
			AimlGuiClient.ignoreStore().permanentIgnore(mod.id());
		}
		Minecraft mc = Minecraft.getInstance();
		ModDetailScreen fresh = new ModDetailScreen(parent, mod, AimlGuiClient.modDiffOf(mod),
				AimlGuiClient.effectiveOf(mod));
		GuiAccess.setScreen(mc, fresh);
		AimlGuiClient.guiState().setMessage(ignored ? "已取消忽略 " + mod.name() : "已永久忽略 " + mod.name());
	}

	private List<DetailEntry> buildEntries() {
		List<DetailEntry> entries = new ArrayList<>();
		entries.add(new DetailEntry("Mod: " + mod.name() + " (" + mod.id() + ")  v" + mod.version(), 0xFFFFFFFF));

		// 更新结论
		String updateText = switch (diff.state()) {
			case NEW -> "更新: 新 Mod";
			case UPDATED -> "更新: 有更新 " + diff.brief() + (diff.isDeletionOnly() ? "（仅删除→自动清理机译）" : "");
			case VERSION_ONLY -> "更新: 仅版本更新（语言无变化，不重译）";
			case UP_TO_DATE -> "更新: 无更新";
		};
		if (diff.versionChanged()) {
			updateText += "  版本 " + diff.fromVersion() + " → " + diff.toVersion();
		}
		entries.add(new DetailEntry(updateText, diff.state() == ModDiffs.State.UPDATED || diff.state() == ModDiffs.State.NEW ? 0xFFFFDD77 : 0xFFAAAAAA));

		boolean ignored = AimlGuiClient.ignoreStore().isIgnored(mod.id());
		boolean skipped = AimlGuiClient.orchestrator().isSessionSkipped(mod.id());
		if (ignored) {
			entries.add(new DetailEntry("状态: 已永久忽略（重新检查不会解除忽略，需点「取消忽略」）", 0xFF888888));
		} else if (skipped) {
			entries.add(new DetailEntry("状态: 本次运行暂时跳过（内存，不落盘；重启后再询问）", 0xFF888888));
		}

		// 有效覆盖率
		entries.add(new DetailEntry(String.format(Locale.ROOT,
				"有效覆盖率: %.1f%%   en 键 %d  有效已译 %d  待译 %d",
				eff.coverage() * 100.0, eff.englishKeyCount(), eff.translatedKeyCount(), eff.pendingCount()), 0xFFAAAAAA));

		if (!eff.staleAiKeys().isEmpty()) {
			entries.add(new DetailEntry("失效机译（对应英文已删除，清理时自动从 zh_cn.ai.json 移除）: " + eff.staleAiKeys().size()
					+ " 条" + sampleOf(eff.staleAiKeys(), 5), 0xFFFFAA55));
		}
		if (!eff.staleHumanKeys().isEmpty()) {
			entries.add(new DetailEntry("失效人工译文（zh_cn.json 中有但英文已删）：" + eff.staleHumanKeys().size()
					+ " 条（不会自动删除，请自行处理）" + sampleOf(eff.staleHumanKeys(), 5), 0xFFFF5555));
		}
		if (!eff.outdatedHumanKeys().isEmpty()) {
			entries.add(new DetailEntry("英文已更新但人工译文保留（可能已过时）：" + eff.outdatedHumanKeys().size()
					+ " 条（不会自动改）" + sampleOf(eff.outdatedHumanKeys(), 5), 0xFFFFAA55));
		}

		// 各命名空间明细
		java.util.Map<String, NamespaceInfo> nsInfos = new java.util.TreeMap<>();
		if (mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns != null && ns.namespace() != null) {
					nsInfos.put(ns.namespace(), ns);
				}
			}
		}
		for (java.util.Map.Entry<String, NsEffective> e : eff.namespaces().entrySet()) {
			String ns = e.getKey();
			NsEffective ne = e.getValue();
			entries.add(new DetailEntry("", 0xFFFFFFFF));
			entries.add(new DetailEntry("命名空间: " + ns, 0xFF55FF55));
			entries.add(new DetailEntry(String.format(Locale.ROOT,
					"  en 键=%d  有效已译=%d  待译=%d  覆盖率=%.1f%%",
					ne.englishKeyCount(), ne.translatedKeyCount(), ne.pendingKeys().size(), ne.coverage() * 100.0), 0xFFAAAAAA));
			NamespaceInfo nsInfo = nsInfos.get(ns);
			int shown = 0;
			if (nsInfo != null) {
				for (LanguageEntry entry : nsInfo.entries()) {
					if (ne.pendingKeySet().contains(entry.key())) {
						if (shown < 8) {
							entries.add(new DetailEntry("    [待译] " + entry.key() + " = " + entry.englishValue(), 0xFFFFAA55));
							shown++;
						}
					}
				}
			}
			if (ne.pendingKeys().size() > shown) {
				entries.add(new DetailEntry("    ... 还有 " + (ne.pendingKeys().size() - shown) + " 条待译", 0xFF888888));
			}
			if (ne.pendingKeys().isEmpty() && ne.englishKeyCount() > 0) {
				entries.add(new DetailEntry("    （该命名空间已全部有效翻译）", 0xFF55FF55));
			}
		}
		return entries;
	}

	private static String sampleOf(List<String> keys, int max) {
		if (keys == null || keys.isEmpty()) {
			return "";
		}
		List<String> part = keys.subList(0, Math.min(max, keys.size()));
		return "  如: " + String.join(", ", part) + (keys.size() > max ? " …" : "");
	}

	private static class DetailEntry extends VersionObjectEntry<DetailEntry> {
		private final String text;
		private final int color;

		DetailEntry(String text, int color) {
			this.text = text;
			this.color = color;
		}

		@Override
		public Component getNarration() {
			return Component.literal(text);
		}

		@Override
		protected void renderEntry(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float partialTick) {
			net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
			// J1：详情行超长时按可用宽度以「…」截断，避免超出窗口右侧
			String shown = ModListEntry.trimWithEllipsis(font, text, Math.max(40, getContentRight() - getContentX() - 4));
			g.text(font, shown, getContentX(), getContentY(), color);
		}
	}

	private class DetailList extends ObjectSelectionList<DetailEntry> {
		DetailList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
			super(minecraft, width, height, y, itemHeight);
		}

		@Override
		public int getRowWidth() {
			return Math.max(220, ModDetailScreen.this.width - 30);
		}
	}
}
