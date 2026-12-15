package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.gui.GuiState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import com.aimodlocalizer.client.version.AimlScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 页面二：翻译任务进度。从 {@link GuiState}（线程安全快照）在 {@code tick()} 里读取刷新；
 * 「暂停 / 继续 / 取消」经 {@link AimlGuiClient#pauseTranslation()}/{@link AimlGuiClient#resumeTranslation()}/
 * {@link AimlGuiClient#cancelTranslation()} 转给 {@code TranslationCoordinator}（既取消当前 manager，也停止后续队列）。
 */
public class TranslationTaskScreen extends AimlScreen {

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
	protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);

		GuiState state = AimlGuiClient.guiState();
		GuiState.Snapshot s = state.snapshot();
		if (s.status() == GuiState.Status.IDLE) {
			g.centeredText(font, Component.literal("当前无翻译任务"), width / 2, height / 2 - 10, 0xFFAAAAAA);
			return;
		}

		int lineX = 20;
		int y = 36;
		int textMax = Math.max(60, width - 40);
		g.text(font, ModListEntry.trimWithEllipsis(font, "当前翻译 Mod: " + (s.currentModId().isEmpty() ? "-" : s.currentModId()), textMax), lineX, y, 0xFFFFFFFF);
		g.text(font, ModListEntry.trimWithEllipsis(font, "当前模型: " + (s.currentModel().isEmpty() ? "-" : s.currentModel()), textMax), lineX, y + 12, 0xFFFFFFFF);
		g.text(font, "批次: " + s.currentBatch() + " / " + s.batchCount(), lineX, y + 24, 0xFFFFFFFF);
		g.text(font, "已完成 " + s.completedEntries() + " / " + s.totalEntries() + "，失败 " + s.failedEntries(), lineX, y + 36, 0xFFFFFFFF);
		// 等待模型响应的实时可见性（修复「任务卡住无提示」）：显示已等待秒数、单次超时与并发说明
		if (state.isWaitingForModel()) {
			long waited = state.waitingSeconds();
			int to = state.waitingTimeoutSeconds();
			String waitLine = "正在等待模型响应：已等待 " + waited + "s" + (to > 0 ? "（单次超时 " + to + "s）" : "")
					+ "  —— 模型生成整批译文需要时间；若持续超过单次超时，将自动重试/拆小批次";
			g.text(font, ModListEntry.trimWithEllipsis(font, waitLine, textMax), lineX, y + 48, 0xFF55FFFF);
		} else if (s.status() == GuiState.Status.PAUSED) {
			g.text(font, ModListEntry.trimWithEllipsis(font, "已暂停：点「继续」恢复；「取消」会中止在途请求并停止后续队列", textMax),
					lineX, y + 48, 0xFF888888);
		}

		int barX = 20;
		int barY = y + 64;
		int barW = width - 40;
		int barH = 12;
		g.fill(barX, barY, barX + barW, barY + barH, 0xFF333333);
		int pct = s.totalEntries() == 0 ? 0 : (int) Math.min(100L, (long) s.completedEntries() * 100 / s.totalEntries());
		int fillW = barW * pct / 100;
		if (fillW > 0) {
			g.fill(barX, barY, barX + fillW, barY + barH, 0xFF55AA55);
		}
		int statusColor = switch (s.status()) {
			case FAILED -> 0xFFFF5555;
			case CANCELLED -> 0xFFFFAA55;
			case DONE -> 0xFF55FF55;
			case PAUSED -> 0xFFFFFF55;
			default -> 0xFFFFFFFF;
		};
		g.text(font, statusLabel(s.status()), barX, barY + barH + 4, statusColor);

		int msgY = barY + barH + 18;
		String msg = state.message();
		if (!msg.isEmpty()) {
			int color = state.isErrorMessage() ? 0xFFFF5555 : 0xFFFFFF55;
			g.text(font, ModListEntry.trimWithEllipsis(font, msg, textMax), barX, msgY, color);
			msgY += 12;
		}

		// Y9：暂停/取消在批次边界生效的提示（底部按钮上方一行灰字）
		g.text(font, "提示：暂停在当前批次结束后生效；取消会立即中止在途请求并停止后续队列；译完一个 Mod 每批已自动落盘", barX, height - 40, 0xFF888888);

		// J1：失败/超时/校验错误明细（最多展示 4 条，每条按可用宽度截断，超出用「…」）
		List<String> errors = state.lastErrors();
		int shown = 0;
		int errY = msgY + (msg.isEmpty() ? 0 : 2);
		for (String err : errors) {
			if (shown >= 4) {
				g.text(font, "... 另有 " + (errors.size() - shown) + " 条错误", barX, errY, 0xFFAAAAAA);
				break;
			}
			if (errY > height - 44) {
				break; // 不遮挡底部按钮
			}
			g.text(font, ModListEntry.trimWithEllipsis(font, "- " + err, textMax), barX, errY, 0xFFCC8888);
			errY += 11;
			shown++;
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

	private void pause() {
		AimlGuiClient.pauseTranslation();
	}

	private void resume() {
		AimlGuiClient.resumeTranslation();
	}

	private void cancel() {
		AimlGuiClient.cancelTranslation();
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
