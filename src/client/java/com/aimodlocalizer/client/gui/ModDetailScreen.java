package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 详情页：列出某 Mod 各 namespace 的 en 键数 / zh 有效译文数 / 覆盖率 / 状态，以及未译键样例列表（可滚动）。
 */
public class ModDetailScreen extends Screen {

	private final Screen parent;
	private final ModInfo mod;
	private DetailList list;

	public ModDetailScreen(Screen parent, ModInfo mod) {
		super(Component.literal("Mod 详情"));
		this.parent = parent;
		this.mod = mod;
	}

	@Override
	protected void init() {
		addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
				.bounds(width - 60, 8, 52, 20).build());
		this.list = new DetailList(minecraft, width, height, 30, 11);
		this.list.replaceEntries(buildEntries());
		addRenderableWidget(list);
	}

	@Override
	protected void repositionElements() {
		if (list != null) {
			list.updateSizeAndPosition(width, height, 30, height);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
	}

	@Override
	public void onClose() {
		AimlGuiClient.switchScreen(parent);
	}

	private List<DetailEntry> buildEntries() {
		List<DetailEntry> entries = new ArrayList<>();
		entries.add(new DetailEntry("Mod: " + mod.name() + " (" + mod.id() + ")  v" + mod.version(), 0xFFFFFFFF));
		entries.add(new DetailEntry("en 键总数: " + mod.englishKeyCount() + "   已译: " + mod.translatedKeyCount()
				+ "   未译: " + mod.untranslatedKeyCount(), 0xFFAAAAAA));
		entries.add(new DetailEntry(String.format(Locale.ROOT, "总覆盖率: %.1f%%", mod.coverage() * 100.0), 0xFFAAAAAA));

		for (NamespaceInfo ns : mod.namespaces()) {
			entries.add(new DetailEntry("", 0xFFFFFFFF));
			entries.add(new DetailEntry("命名空间: " + ns.namespace(), 0xFF55FF55));
			entries.add(new DetailEntry("  en 键数=" + ns.englishKeyCount()
					+ "   zh 有效译文=" + ns.translatedKeyCount()
					+ String.format(Locale.ROOT, "   覆盖率=%.1f%%", ns.coverage() * 100.0)
					+ "   状态=" + statusLabel(ns), 0xFFAAAAAA));

			int shown = 0;
			int totalUntranslated = 0;
			for (LanguageEntry e : ns.entries()) {
				if (!e.translated()) {
					totalUntranslated++;
					if (shown < 8) {
						entries.add(new DetailEntry("    [未译] " + e.key() + " = " + e.englishValue(), 0xFFFFAA55));
						shown++;
					}
				}
			}
			if (totalUntranslated > shown) {
				entries.add(new DetailEntry("    ... 还有 " + (totalUntranslated - shown) + " 个未译键", 0xFF888888));
			}
			if (totalUntranslated == 0 && ns.englishKeyCount() > 0) {
				entries.add(new DetailEntry("    （该命名空间已全部汉化）", 0xFF55FF55));
			}
		}
		return entries;
	}

	private static String statusLabel(NamespaceInfo ns) {
		return switch (ns.status()) {
			case COMPLETE -> "已汉化";
			case PARTIAL -> "部分汉化";
			case UNTRANSLATED -> "未汉化";
			case NO_ENGLISH -> "无英文";
			case NO_LANGUAGE_FILES -> "无语言文件";
		};
	}

	private static class DetailEntry extends ObjectSelectionList.Entry<DetailEntry> {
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
		public void extractContent(GuiGraphicsExtractor g, boolean hovered) {
			g.text(Minecraft.getInstance().font, text, getContentX(), getContentY(), color);
		}
	}

	private class DetailList extends ObjectSelectionList<DetailEntry> {
		DetailList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
			super(minecraft, width, height, y, itemHeight);
		}

		/** 放宽行宽，尽量让「key = 英文原文」长行完整显示。 */
		@Override
		public int getRowWidth() {
			return Math.max(220, ModDetailScreen.this.width - 30);
		}
	}
}
