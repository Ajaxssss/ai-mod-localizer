package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.gui.ModDiffs;
import com.aimodlocalizer.client.version.GuiCompat;
import com.aimodlocalizer.client.version.VersionSelectionEntry;
import com.aimodlocalizer.gui.ModFilters;
import com.aimodlocalizer.scanner.model.ModInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import com.aimodlocalizer.client.version.AimlGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * 页面一的列表条目（Phase 5 扩展）：显示 Mod 名称/ID/版本、<b>有效覆盖率</b>（叠加人工 zh_cn.json 与机译 zh_cn.ai.json）、
 * 待译/未翻完数、真实「更新」结论（新 Mod / 有更新 +a ~m -r / 仅版本更新（语言无变化）/ 上次未翻完 / 无更新 / 已忽略 / 本次跳过），
 * 并内嵌「开始汉化 / 重新翻译 / 忽略(取消忽略) / 详情」四个按钮。
 */
public final class ModListEntry extends VersionSelectionEntry<ModListEntry> {

	private final ModManagementScreen screen;
	private final ModInfo mod;
	private final ModDiffs.ModDiff diff;
	private final boolean ignored;
	private final boolean sessionSkipped;
	private final double effectiveCoverage;
	private final int pendingCount;
	private final Button startButton;
	private final Button retranslateButton;
	private final Button ignoreButton;
	private final Button detailButton;

	public ModListEntry(ModManagementScreen screen, ModInfo mod, ModDiffs.ModDiff diff, boolean ignored,
			boolean sessionSkipped, double effectiveCoverage, int pendingCount) {
		this.screen = screen;
		this.mod = mod;
		this.diff = diff;
		this.ignored = ignored;
		this.sessionSkipped = sessionSkipped;
		this.effectiveCoverage = effectiveCoverage;
		this.pendingCount = Math.max(0, pendingCount);

		this.startButton = Button.builder(Component.literal("开始汉化"), b -> screen.startTranslate(mod))
				.bounds(0, 0, 56, 18).build();
		this.retranslateButton = Button.builder(Component.literal("重新翻译"), b -> screen.retranslate(mod))
				.bounds(0, 0, 56, 18).build();
		// M6：已忽略 → 取消忽略；未忽略 → 打开三选一忽略动作屏（暂时跳过/永久忽略/取消）
		this.ignoreButton = Button.builder(Component.literal(ignored ? "取消忽略" : "忽略"), b -> screen.onIgnoreButton(mod))
				.bounds(0, 0, 56, 18).build();
		this.detailButton = Button.builder(Component.literal("详情"), b -> screen.openDetail(mod))
				.bounds(0, 0, 56, 18).build();

		boolean nothingToDo = mod.englishKeyCount() == 0;
		boolean builtin = ModFilters.isBuiltin(mod);
		startButton.active = !builtin && !ignored && !nothingToDo && pendingCount > 0;
		retranslateButton.active = !builtin && !ignored && !nothingToDo;
		// ignoreButton 保持可点（已忽略时是「取消忽略」，未忽略时打开忽略动作屏）
	}

	public ModInfo mod() {
		return mod;
	}

	@Override
	public List<? extends GuiEventListener> children() {
		return List.of(startButton, retranslateButton, ignoreButton, detailButton);
	}

	@Override
	public List<? extends NarratableEntry> narratables() {
		return List.of(startButton, retranslateButton, ignoreButton, detailButton);
	}

	@Override
	protected void renderEntry(AimlGraphics g, int mouseX, int mouseY, boolean hovered, float partialTick) {
		int x = getContentX();
		int y = getContentY();
		int right = getContentRight();

		// 右侧两列按钮的位置先算出来：文字可用宽度严格限制在按钮列左侧，超长名称用「…」截断（Y4）
		int btnW = 56;
		int btnH = 18;
		int col1 = right - btnW * 2 - 2;
		int col2 = right - btnW;
		int textMaxWidth = Math.max(24, col1 - x - 6);
		Font font = Minecraft.getInstance().font;

		int nameColor = ignored ? 0xFF8A8A8A : (sessionSkipped ? 0xFFBBBBBB : 0xFFFFFFFF);
		String nameLine = trimWithEllipsis(font, mod.name() + " (" + mod.id() + ")", textMaxWidth);
		g.text(font, nameLine, x, y, nameColor);

		String coverage = String.format(Locale.ROOT, "%.0f%%", effectiveCoverage * 100.0);
		// Phase 5：覆盖率改为有效覆盖率；「更新」列由真实 diff 结论填充（Phase 4 的「未知」占位已被替换）
		String line2 = "v" + mod.version() + "  覆盖率 " + coverage + "  更新: " + updateLabel();
		String line3 = "";
		if (pendingCount > 0) {
			line3 = "待译/未翻完 " + pendingCount + " 条";
		}
		g.text(font, trimWithEllipsis(font, line2, textMaxWidth), x, y + 11, ignored ? 0xFF6F6F6F : 0xFFAAAAAA);
		if (!line3.isEmpty()) {
			g.text(font, trimWithEllipsis(font, line3, textMaxWidth), x, y + 22, 0xFFFFAA55);
		}

		position(startButton, col1, y, btnW, btnH);
		position(retranslateButton, col2, y, btnW, btnH);
		position(ignoreButton, col1, y + btnH + 2, btnW, btnH);
		position(detailButton, col2, y + btnH + 2, btnW, btnH);

		GuiCompat.renderWidget(startButton, g, mouseX, mouseY, partialTick);
		GuiCompat.renderWidget(retranslateButton, g, mouseX, mouseY, partialTick);
		GuiCompat.renderWidget(ignoreButton, g, mouseX, mouseY, partialTick);
		GuiCompat.renderWidget(detailButton, g, mouseX, mouseY, partialTick);
	}

	/** 「更新」列文案：真实 diff 结论（四类）+ 忽略/本次跳过/上次未翻完。 */
	private String updateLabel() {
		if (ModFilters.isBuiltin(mod)) {
			return "内置 Mod（不参与自动化/翻译）"; // Y1
		}
		if (ignored) {
			return "已忽略";
		}
		if (sessionSkipped) {
			return "本次跳过（重启再问）";
		}
		if (diff == null) {
			return "未知";
		}
		return switch (diff.state()) {
			case NEW -> "新 Mod";
			case UPDATED -> diff.isDeletionOnly()
					? "有更新 " + diff.brief() + "（仅删除→自动清理）"
					: "有更新 " + diff.brief();
			case VERSION_ONLY -> "仅版本更新（语言无变化）";
			case UP_TO_DATE -> pendingCount > 0 ? "上次未翻完" : "无更新";
		};
	}

	private void position(Button b, int bx, int by, int bw, int bh) {
		b.setX(bx);
		b.setY(by);
	}

	/** 按像素宽度裁剪文本，超出时以 {@code …} 结尾（省略号本身也计入宽度）。 */
	public static String trimWithEllipsis(Font font, String text, int maxWidth) {
		if (text == null) {
			return "";
		}
		if (font.width(text) <= maxWidth) {
			return text;
		}
		String ellipsis = "…";
		int ellipsisWidth = font.width(ellipsis);
		if (ellipsisWidth >= maxWidth) {
			return "";
		}
		int end = text.length();
		while (end > 0 && font.width(text.substring(0, end)) + ellipsisWidth > maxWidth) {
			end--;
		}
		return text.substring(0, end) + ellipsis;
	}
}
