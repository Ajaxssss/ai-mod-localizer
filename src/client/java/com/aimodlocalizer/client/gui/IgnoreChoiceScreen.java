package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.scanner.model.ModInfo;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import com.aimodlocalizer.client.version.AimlScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * M6：忽略动作三选一屏（行内「忽略」按钮打开）：
 * 暂时跳过（P1：仅本次运行内存，下次启动再问）/ 永久忽略（落盘，重启仍生效）/ 取消（返回不改）。
 */
public class IgnoreChoiceScreen extends AimlScreen {

	private final ModManagementScreen parent;
	private final ModInfo mod;

	public IgnoreChoiceScreen(ModManagementScreen parent, ModInfo mod) {
		super(Component.literal("忽略 Mod"));
		this.parent = parent;
		this.mod = mod;
	}

	@Override
	protected void init() {
		int bw = 84;
		int bh = 20;
		int gap = 8;
		int x0 = (width - (bw * 3 + gap * 2)) / 2;
		int cy = height / 2;
		addRenderableWidget(Button.builder(Component.literal("暂时跳过"), b -> skipThisSession())
				.bounds(x0, cy + 8, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("永久忽略"), b -> ignorePermanently())
				.bounds(x0 + bw + gap, cy + 8, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("取消"), b -> AimlGuiClient.switchScreen(parent))
				.bounds(x0 + (bw + gap) * 2, cy + 8, bw, bh).build());
	}

	@Override
	protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		int cy = height / 2;
		g.centeredText(font, title, width / 2, cy - 44, 0xFFFFFFFF);
		String line1 = "Mod：" + mod.name() + " (" + mod.id() + ")";
		int maxW = Math.max(80, width - 40);
		g.centeredText(font, Component.literal(ModListEntry.trimWithEllipsis(font, line1, maxW)), width / 2, cy - 24, 0xFFDDDDDD);
		g.centeredText(font, Component.literal("暂时跳过：仅本次运行有效，下次启动会再次询问（不落盘）"), width / 2, cy - 10, 0xFFAAAAAA);
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		AimlGuiClient.switchScreen(parent);
	}

	private void skipThisSession() {
		AimlGuiClient.orchestrator().skipSession(mod.id());
		// 若之前被永久忽略则先解除，保证「本次跳过」语义（内存）而非永久
		AimlGuiClient.ignoreStore().unignore(mod.id());
		AimlGuiClient.switchScreen(parent);
		AimlGuiClient.guiState().setMessage(mod.name() + " 已暂时跳过（仅本次运行，重启后再询问）");
	}

	private void ignorePermanently() {
		AimlGuiClient.orchestrator().clearSessionSkipped(mod.id());
		AimlGuiClient.ignoreStore().permanentIgnore(mod.id());
		AimlGuiClient.switchScreen(parent);
		AimlGuiClient.guiState().setMessage(mod.name() + " 已永久忽略（可随时取消忽略或点「重新检查」）");
	}
}
