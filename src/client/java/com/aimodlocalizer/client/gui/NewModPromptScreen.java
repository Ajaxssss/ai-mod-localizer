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
 * 三按钮询问屏（重新扫描后出现「新增的未汉化 Mod」时弹出）：开始汉化 / 暂不处理 / 永久忽略。
 * 内置 ConfirmScreen 只有两按钮，故自定义三按钮。
 *
 * <p>「开始汉化」把整批 Mod 一次性交给 {@link AimlGuiClient#submitTranslations(List, boolean)}
 * 进入顺序队列（逐个 Mod 执行、进度聚合、可取消），而不是循环多次提交互相覆盖状态（R3）。</p>
 */
public class NewModPromptScreen extends Screen {

	private final ModManagementScreen parent;
	private final List<ModInfo> mods;
	private final int skippedCount;

	public NewModPromptScreen(ModManagementScreen parent, List<ModInfo> mods) {
		this(parent, mods, 0);
	}

	/**
	 * @param skippedCount 因单次提示上限（{@code ModManagementScreen.MAX_PROMPT_MODS}）未列出的其余新增 Mod 数
	 */
	public NewModPromptScreen(ModManagementScreen parent, List<ModInfo> mods, int skippedCount) {
		super(Component.literal("发现未汉化 Mod"));
		this.parent = parent;
		this.mods = mods == null ? List.of() : List.copyOf(mods);
		this.skippedCount = Math.max(0, skippedCount);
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
		addRenderableWidget(Button.builder(Component.literal("暂不处理"), b -> AimlGuiClient.switchScreen(parent))
				.bounds(x0 + bw + gap, cy + 20, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("永久忽略"), b -> ignoreAll())
				.bounds(x0 + (bw + gap) * 2, cy + 20, bw, bh).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		int cy = height / 2;
		g.centeredText(font, title, width / 2, cy - 48, 0xFFFFFFFF);
		String names = mods.stream().map(ModInfo::name).collect(Collectors.joining("、"));
		if (skippedCount > 0) {
			names += " 等共 " + (mods.size() + skippedCount) + " 个";
		}
		int textMaxWidth = Math.max(80, width - 40);
		g.textWithWordWrap(font, Component.literal(names), 20, cy - 28, textMaxWidth, 0xFFAAAAAA);

		String msg = AimlGuiClient.guiState().message();
		if (!msg.isEmpty()) {
			int color = AimlGuiClient.guiState().isErrorMessage() ? 0xFFFF5555 : 0xFFFFFF55;
			g.centeredText(font, Component.literal(ModListEntry.trimWithEllipsis(font, msg, textMaxWidth)),
					width / 2, cy - 4, color);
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

	private void startAll() {
		AimlGuiClient.guiState().clearMessage();
		boolean started = AimlGuiClient.submitTranslations(mods, false);
		if (started) {
			AimlGuiClient.switchScreen(new TranslationTaskScreen(parent));
		} else if (AimlGuiClient.isTranslationActive()) {
			// 已有任务在跑：保留「已有任务」错误消息并直接进任务页查看
			minecraft.gui.setScreen(new TranslationTaskScreen(parent));
		}
		// 其余失败（没有需要翻译的条目）：留在本屏显示 guiState 消息
	}

	private void ignoreAll() {
		Set<String> ids = mods.stream().map(ModInfo::id).collect(Collectors.toSet());
		AimlGuiClient.ignoreStore().permanentIgnore(ids);
		minecraft.gui.setScreen(parent);
		AimlGuiClient.guiState().setMessage("已永久忽略 " + ids.size() + " 个 Mod");
	}
}
