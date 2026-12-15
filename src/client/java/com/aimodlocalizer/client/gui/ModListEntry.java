package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.TranslationStatus;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * 页面一的列表条目：显示 Mod 名称/ID/版本/覆盖率/状态/未译数，并内嵌「开始汉化 / 重新翻译 / 忽略 / 详情」四个按钮。
 * 基于 {@link ContainerObjectSelectionList.Entry}，按钮作为子 widget 参与点击与焦点。
 */
public final class ModListEntry extends ContainerObjectSelectionList.Entry<ModListEntry> {

	private final ModManagementScreen screen;
	private final ModInfo mod;
	private final Button startButton;
	private final Button retranslateButton;
	private final Button ignoreButton;
	private final Button detailButton;

	public ModListEntry(ModManagementScreen screen, ModInfo mod) {
		this.screen = screen;
		this.mod = mod;
		this.startButton = Button.builder(Component.literal("开始汉化"), b -> screen.startTranslate(mod)).build();
		this.retranslateButton = Button.builder(Component.literal("重新翻译"), b -> screen.retranslate(mod)).build();
		this.ignoreButton = Button.builder(Component.literal("忽略"), b -> screen.ignoreMod(mod)).build();
		this.detailButton = Button.builder(Component.literal("详情"), b -> screen.openDetail(mod)).build();

		boolean ignored = screen.isIgnored(mod.id());
		boolean nothingToDo = mod.englishKeyCount() == 0;
		startButton.active = !ignored && !nothingToDo && mod.untranslatedKeyCount() > 0;
		retranslateButton.active = !ignored && !nothingToDo;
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
	public void extractContent(GuiGraphicsExtractor g, boolean hovered) {
		int x = getContentX();
		int y = getContentY();
		int right = getContentRight();
		boolean ignored = screen.isIgnored(mod.id());

		// 右侧两列按钮的位置先算出来：文字可用宽度严格限制在按钮列左侧，超长名称用「…」截断，
		// 避免长 Mod 名/ID 溢出压到「开始汉化 / 重新翻译」按钮上（Y4）。
		int btnW = 56;
		int btnH = 18;
		int col1 = right - btnW * 2 - 2;
		int col2 = right - btnW;
		int textMaxWidth = Math.max(24, col1 - x - 6);
		Font font = screen.getFont();

		int nameColor = ignored ? 0xFF8A8A8A : 0xFFFFFFFF;
		String nameLine = trimWithEllipsis(font, mod.name() + " (" + mod.id() + ")", textMaxWidth);
		g.text(font, nameLine, x, y, nameColor);

		String coverage = String.format(Locale.ROOT, "%.0f%%", mod.coverage() * 100.0);
		// 「更新」列：需求要求展示该 Mod 是否存在更新；本期不联网查询，按用户决定以占位「未知」显示（Y3）。
		String line2 = "v" + mod.version() + "  覆盖率 " + coverage + "  " + statusLabel(mod.status())
				+ "  更新: 未知";
		if (mod.untranslatedKeyCount() > 0) {
			line2 += "  未译 " + mod.untranslatedKeyCount();
		}
		g.text(font, trimWithEllipsis(font, line2, textMaxWidth), x, y + 13, ignored ? 0xFF6F6F6F : 0xFFAAAAAA);

		position(startButton, col1, y, btnW, btnH);
		position(retranslateButton, col2, y, btnW, btnH);
		position(ignoreButton, col1, y + btnH + 2, btnW, btnH);
		position(detailButton, col2, y + btnH + 2, btnW, btnH);

		startButton.extractRenderState(g);
		retranslateButton.extractRenderState(g);
		ignoreButton.extractRenderState(g);
		detailButton.extractRenderState(g);
	}

	/** 按像素宽度裁剪文本，超出时以 {@code …} 结尾（省略号本身也计入宽度）。 */
	static String trimWithEllipsis(Font font, String text, int maxWidth) {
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

	private void position(Button b, int bx, int by, int bw, int bh) {
		b.setX(bx);
		b.setY(by);
		b.setWidth(bw);
		b.setHeight(bh);
	}

	private String statusLabel(TranslationStatus status) {
		return switch (status) {
			case COMPLETE -> "已汉化";
			case PARTIAL -> "部分汉化";
			case UNTRANSLATED -> "未汉化";
			case NO_ENGLISH -> "无英文";
			case NO_LANGUAGE_FILES -> "无语言文件";
		};
	}
}
