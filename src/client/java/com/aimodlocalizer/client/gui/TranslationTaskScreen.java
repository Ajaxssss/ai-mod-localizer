package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.gui.GuiState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 页面二：翻译任务进度。从 {@link GuiState}（线程安全快照）在 {@code tick()} 里读取刷新；
 * 「暂停 / 继续 / 取消」真实调用 {@code TranslationManager} 的 pause/resume/cancel。
 */
public class TranslationTaskScreen extends Screen {

	private final Screen parent;
	private Button pauseButton;
	private Button resumeButton;
	private Button cancelButton;

	public TranslationTaskScreen(Screen parent) {
		super(Component.literal("翻译任务"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int bh = 20;
		int y = height - 28;
		int bw = 56;
		int gap = 6;
		pauseButton = Button.builder(Component.literal("暂停"), b -> pause()).bounds(width / 2 - bw - gap, y, bw, bh).build();
		resumeButton = Button.builder(Component.literal("继续"), b -> resume()).bounds(width / 2, y, bw, bh).build();
		cancelButton = Button.builder(Component.literal("取消"), b -> cancel()).bounds(width / 2 + bw + gap, y, bw, bh).build();
		addRenderableWidget(pauseButton);
		addRenderableWidget(resumeButton);
		addRenderableWidget(cancelButton);
		addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose()).bounds(width - 60, 8, 50, bh).build());
	}

	@Override
	public void tick() {
		GuiState.Snapshot s = AimlGuiClient.guiState().snapshot();
		boolean running = s.status() == GuiState.Status.RUNNING;
		boolean paused = s.status() == GuiState.Status.PAUSED;
		pauseButton.active = running;
		resumeButton.active = paused;
		cancelButton.active = running || paused;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);

		GuiState.Snapshot s = AimlGuiClient.guiState().snapshot();
		if (s.status() == GuiState.Status.IDLE) {
			g.centeredText(font, Component.literal("当前无翻译任务"), width / 2, height / 2 - 10, 0xFFAAAAAA);
			return;
		}

		int lineX = 20;
		int y = 40;
		g.text(font, "当前翻译 Mod: " + (s.currentModId().isEmpty() ? "-" : s.currentModId()), lineX, y, 0xFFFFFFFF);
		g.text(font, "当前模型: " + (s.currentModel().isEmpty() ? "-" : s.currentModel()), lineX, y + 12, 0xFFFFFFFF);
		g.text(font, "批次: " + s.currentBatch() + " / " + s.batchCount(), lineX, y + 24, 0xFFFFFFFF);
		g.text(font, "已完成 " + s.completedEntries() + " / " + s.totalEntries() + "，失败 " + s.failedEntries(), lineX, y + 36, 0xFFFFFFFF);

		int barX = 20;
		int barY = y + 52;
		int barW = width - 40;
		int barH = 12;
		g.fill(barX, barY, barX + barW, barY + barH, 0xFF333333);
		int pct = s.totalEntries() == 0 ? 0 : (int) ((long) s.completedEntries() * 100 / s.totalEntries());
		int fillW = barW * pct / 100;
		if (fillW > 0) {
			g.fill(barX, barY, barX + fillW, barY + barH, 0xFF55AA55);
		}
		g.text(font, statusLabel(s.status()), barX, barY + barH + 4, 0xFFFFFFFF);

		String msg = AimlGuiClient.guiState().message();
		if (!msg.isEmpty()) {
			g.text(font, msg, barX, barY + barH + 18, 0xFFFFFF55);
		}
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	private void pause() {
		AimlGuiClient.translationManager().pause();
		AimlGuiClient.guiState().setStatus(GuiState.Status.PAUSED);
	}

	private void resume() {
		AimlGuiClient.translationManager().resume();
		AimlGuiClient.guiState().setStatus(GuiState.Status.RUNNING);
	}

	private void cancel() {
		AimlGuiClient.translationManager().cancel();
		AimlGuiClient.guiState().setStatus(GuiState.Status.CANCELLED);
	}

	private String statusLabel(GuiState.Status status) {
		return switch (status) {
			case IDLE -> "空闲";
			case RUNNING -> "运行中";
			case PAUSED -> "已暂停";
			case CANCELLED -> "已取消";
			case DONE -> "已完成";
			case FAILED -> "失败";
		};
	}
}
