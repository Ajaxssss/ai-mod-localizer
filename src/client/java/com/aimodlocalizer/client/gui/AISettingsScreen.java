package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.ai.AIConfig;
import com.aimodlocalizer.ai.AIProviderType;
import com.aimodlocalizer.ai.OpenAICompatibleProvider;
import com.aimodlocalizer.ai.TranslateBatchRequest;
import com.aimodlocalizer.ai.TranslateBatchResult;
import com.aimodlocalizer.gui.AiSettingsStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 页面三：AI 设置表单。非敏感字段落盘 {@link AiSettingsStore}，apiKey 存 {@code CredentialStore}
 * （内存会话内，不落盘、不回显）。Provider 目前仅「OpenAI 兼容」可用，其余标注未实现。
 */
public class AISettingsScreen extends Screen {

	private static final int ROW_H = 22;
	private static final int TOP = 32;
	private static final int LABEL_X = 20;
	private static final int INPUT_X = 140;
	private static final int INPUT_W = 200;
	private static final int INPUT_H = 20;

	private final Screen parent;
	private CycleButton<ProviderChoice> providerButton;
	private EditBox baseUrlBox;
	private EditBox apiKeyBox;
	private EditBox modelBox;
	private TemperatureSlider temperatureSlider;
	private EditBox batchBox;
	private EditBox timeoutBox;
	private EditBox retryBox;

	private enum ProviderChoice {
		OPENAI_COMPATIBLE("OpenAI 兼容"),
		OPENAI("OpenAI (未实现)"),
		ANTHROPIC("Anthropic (未实现)"),
		GEMINI("Gemini (未实现)");

		final String label;

		ProviderChoice(String label) {
			this.label = label;
		}
	}

	public AISettingsScreen(Screen parent) {
		super(Component.literal("AI 设置"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		AiSettingsStore.Settings s = AimlGuiClient.settingsStore().get();

		providerButton = CycleButton.<ProviderChoice>builder(c -> Component.literal(c.label), () -> ProviderChoice.OPENAI_COMPATIBLE)
				.withValues(List.of(ProviderChoice.values()))
				.displayOnlyValue()
				.create(INPUT_X, TOP, INPUT_W, INPUT_H, Component.literal("Provider"), (btn, v) -> {
				});
		addRenderableWidget(providerButton);

		baseUrlBox = new EditBox(font, INPUT_X, TOP + ROW_H, INPUT_W, INPUT_H, Component.literal("Base URL"));
		baseUrlBox.setMaxLength(512);
		baseUrlBox.setValue(s.baseUrl());
		addRenderableWidget(baseUrlBox);

		apiKeyBox = new EditBox(font, INPUT_X, TOP + ROW_H * 2, INPUT_W, INPUT_H, Component.literal("API Key"));
		apiKeyBox.setMaxLength(512);
		apiKeyBox.setValue("");
		apiKeyBox.setHint(Component.literal(AimlGuiClient.apiKey().isEmpty() ? "未设置" : "已保存，输入覆盖"));
		addRenderableWidget(apiKeyBox);

		modelBox = new EditBox(font, INPUT_X, TOP + ROW_H * 3, INPUT_W, INPUT_H, Component.literal("Model ID"));
		modelBox.setMaxLength(128);
		modelBox.setValue(s.model());
		addRenderableWidget(modelBox);

		temperatureSlider = new TemperatureSlider(INPUT_X, TOP + ROW_H * 4, INPUT_W, INPUT_H, s.temperature());
		addRenderableWidget(temperatureSlider);

		batchBox = new EditBox(font, INPUT_X, TOP + ROW_H * 5, INPUT_W, INPUT_H, Component.literal("Batch Size"));
		batchBox.setMaxLength(6);
		batchBox.setValue(String.valueOf(s.batchSize()));
		addRenderableWidget(batchBox);

		timeoutBox = new EditBox(font, INPUT_X, TOP + ROW_H * 6, INPUT_W, INPUT_H, Component.literal("Timeout(s)"));
		timeoutBox.setMaxLength(6);
		timeoutBox.setValue(String.valueOf(s.timeoutSeconds()));
		addRenderableWidget(timeoutBox);

		retryBox = new EditBox(font, INPUT_X, TOP + ROW_H * 7, INPUT_W, INPUT_H, Component.literal("Retry Count"));
		retryBox.setMaxLength(3);
		retryBox.setValue(String.valueOf(s.maxRetries()));
		addRenderableWidget(retryBox);

		int by = height - 28;
		int bw = 60;
		int bh = 20;
		int gap = 6;
		addRenderableWidget(Button.builder(Component.literal("测试连接"), b -> testConnection())
				.bounds(width - (bw * 4 + gap * 3) - 8, by, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("保存设置"), b -> saveSettings())
				.bounds(width - (bw * 3 + gap * 2) - 8, by, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("删除凭据"), b -> deleteCredential())
				.bounds(width - (bw * 2 + gap) - 8, by, bw, bh).build());
		addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
				.bounds(width - bw - 8, by, bw, bh).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);

		label(g, "Provider", 0);
		label(g, "Base URL", 1);
		label(g, "API Key", 2);
		label(g, "Model ID", 3);
		label(g, "Temperature", 4);
		label(g, "Batch Size", 5);
		label(g, "Timeout(s)", 6);
		label(g, "Retry Count", 7);

		String msg = AimlGuiClient.guiState().message();
		if (!msg.isEmpty()) {
			g.text(font, msg, LABEL_X, height - 50, 0xFFFFFF55);
		}
	}

	private void label(GuiGraphicsExtractor g, String text, int row) {
		g.text(font, text, LABEL_X, TOP + row * ROW_H + 5, 0xFFAAAAAA);
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	// ------------------------------------------------------------------
	// 动作
	// ------------------------------------------------------------------

	private void testConnection() {
		AiSettingsStore.Settings prev = AimlGuiClient.settingsStore().get();
		String baseUrl = baseUrlBox.getValue().trim();
		if (baseUrl.isEmpty()) {
			baseUrl = prev.baseUrl();
		}
		String model = modelBox.getValue().trim();
		if (model.isEmpty()) {
			model = prev.model();
		}
		String key = apiKeyBox.getValue();
		if (key.isBlank()) {
			key = AimlGuiClient.apiKey();
		}
		AIConfig cfg = new AIConfig(AIProviderType.OPENAI, baseUrl, key, model, temperatureSlider.temperature(),
				4096, parseInt(timeoutBox.getValue(), prev.timeoutSeconds()), parseInt(retryBox.getValue(), prev.maxRetries()),
				parseInt(batchBox.getValue(), prev.batchSize()));
		OpenAICompatibleProvider provider = new OpenAICompatibleProvider(cfg.baseUrl(), cfg.apiKey());
		AimlGuiClient.guiState().setMessage("正在测试连接...");
		AimlGuiClient.runOffThread(() -> {
			TranslateBatchRequest req = new TranslateBatchRequest(Map.of("probe", "OK"), "zh_cn", cfg.model(),
					cfg.temperature(), cfg.maxTokens(), Duration.ofSeconds(Math.max(1, cfg.timeoutSeconds())));
			TranslateBatchResult result;
			try {
				result = provider.translateBatch(req).join();
			} catch (RuntimeException e) {
				result = TranslateBatchResult.failure(e.getMessage() == null ? "unknown" : e.getMessage());
			}
			final String msg = result.success() ? "连接成功" : "连接失败: " + result.error();
			Minecraft mc = Minecraft.getInstance();
			mc.execute(() -> AimlGuiClient.guiState().setMessage(msg));
		});
	}

	private void saveSettings() {
		AiSettingsStore.Settings prev = AimlGuiClient.settingsStore().get();
		String baseUrl = baseUrlBox.getValue().trim();
		if (baseUrl.isEmpty()) {
			baseUrl = prev.baseUrl();
		}
		String model = modelBox.getValue().trim();
		if (model.isEmpty()) {
			model = prev.model();
		}
		AiSettingsStore.Settings s = new AiSettingsStore.Settings("OPENAI", baseUrl, model, temperatureSlider.temperature(),
				4096, parseInt(timeoutBox.getValue(), prev.timeoutSeconds()), parseInt(retryBox.getValue(), prev.maxRetries()),
				parseInt(batchBox.getValue(), prev.batchSize()));
		AimlGuiClient.settingsStore().save(s);

		String key = apiKeyBox.getValue();
		if (!key.isBlank()) {
			AimlGuiClient.saveApiKey(key);
			apiKeyBox.setValue("");
			apiKeyBox.setHint(Component.literal("已保存，输入覆盖"));
		}
		AimlGuiClient.guiState().setMessage("设置已保存");
	}

	private void deleteCredential() {
		AimlGuiClient.clearApiKey();
		apiKeyBox.setValue("");
		apiKeyBox.setHint(Component.literal("未设置"));
		AimlGuiClient.guiState().setMessage("凭据已删除");
	}

	private static int parseInt(String s, int def) {
		try {
			return Integer.parseInt(s.trim());
		} catch (RuntimeException e) {
			return def;
		}
	}

	private static double clamp01(double v) {
		return Math.max(0.0, Math.min(1.0, v));
	}

	private static class TemperatureSlider extends AbstractSliderButton {
		TemperatureSlider(int x, int y, int w, int h, double temperature) {
			super(x, y, w, h, Component.literal(""), clamp01(temperature / 2.0));
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.literal(String.format(Locale.ROOT, "%.2f", value * 2.0)));
		}

		@Override
		protected void applyValue() {
			// 值保存在 value（0..1），读取时 *2 映射到 0..2
		}

		double temperature() {
			return value * 2.0;
		}
	}
}
