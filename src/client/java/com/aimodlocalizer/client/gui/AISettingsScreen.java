package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.client.version.GuiAccess;

import com.aimodlocalizer.ai.AIConfig;
import com.aimodlocalizer.ai.AIProviderType;
import com.aimodlocalizer.ai.OpenAICompatibleProvider;
import com.aimodlocalizer.ai.TranslateBatchRequest;
import com.aimodlocalizer.ai.TranslateBatchResult;
import com.aimodlocalizer.gui.AiSettingsForm;
import com.aimodlocalizer.gui.AiSettingsStore;
import com.aimodlocalizer.gui.AutomationMode;
import com.aimodlocalizer.scanner.model.ScanResult;
import net.minecraft.client.Minecraft;
import com.aimodlocalizer.client.version.AimlGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import com.aimodlocalizer.client.version.AimlScreen;
import com.aimodlocalizer.client.version.AimlWidgets;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 页面三：AI 设置表单。
 *
 * <ul>
 *   <li><b>Provider（Y1）</b>：只列出唯一已实现的「OpenAI 兼容」，不再展示点不动的未实现选项（OpenAI/Anthropic/Gemini），
 *       保证下拉显示与实际构造 {@link AIProviderType#OPENAI} 一致；</li>
 *   <li><b>数值校验（R1）</b>：保存/测试连接前统一走 {@link AiSettingsForm#parse} 校验全部输入，非法时用红色错误消息提示，
 *       <b>不落盘、不构造 AIConfig、不发起连接</b>；{@link AiSettingsStore} 自身也在读写时夹紧坏值，旧坏配置不会让游戏崩溃；</li>
 *   <li><b>滚动（Y5）</b>：表单区可随鼠标滚轮滚动（带滚动条），在 GUI Scale 3 等小逻辑高度下也不越界；底部操作按钮固定不滚动；
 *       提示消息固定在底栏上方独立一行，不再压住 Retry Count 输入框；</li>
 *   <li><b>测试连接（J3）</b>：运行中禁用按钮防重入；空 API Key 直接提示不联网；</li>
 *   <li><b>凭据（J2）</b>：API Key 存储由 CredentialStore 决定：26.4 Windows 走 DPAPI 加密落盘；legacy（Java17/21）与 mac/Linux 仅会话内存；
 *       底栏常驻灰字提示重启后需重新输入。</li>
 * </ul>
 */
public class AISettingsScreen extends AimlScreen {

	private static final int HEADER_H = 22;
	private static final int ROW_H = 24;
	private static final int LABEL_X = 16;
	private static final int INPUT_X = 140;
	private static final int INPUT_W = 200;
	private static final int INPUT_H = 20;
	private static final int ROW_COUNT = 10;
	private static final int SCROLLBAR_HIT = 12;
	private static final String[] LABELS = {
			"Provider", "Base URL", "API Key", "Model ID", "Temperature", "Batch Size", "Timeout(s)", "Retry Count",
			"自动化模式", "并发请求数"
	};

	private final Screen parent;
	private CycleButton<ProviderChoice> providerButton;
	private EditBox baseUrlBox;
	private EditBox apiKeyBox;
	private EditBox modelBox;
	private TemperatureSlider temperatureSlider;
	private EditBox batchBox;
	private EditBox timeoutBox;
	private EditBox retryBox;
	private CycleButton<AutomationMode> automationButton;
	private EditBox concurrencyBox;

	private final List<AbstractWidget> scrollWidgets = new ArrayList<>();
	private final List<Integer> scrollBaseY = new ArrayList<>();
	private final List<Button> footerButtons = new ArrayList<>();
	private Button testButton;

	private int scrollOffset = 0;
	private int maxScroll = 0;
	private int contentTop = 26;
	private int viewportTop = HEADER_H;
	private int viewportBottom = 100;
	private int footerBtnY = 100;
	private int msgY = 90;

	private boolean testingConnection = false;

	/** 唯一可选项：OpenAI 兼容协议（其余 provider 后端尚未实现，故不出现在列表中）。 */
	private enum ProviderChoice {
		OPENAI_COMPATIBLE("OpenAI 兼容");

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

		// 固定底栏 + 可滚动视口几何
		viewportTop = HEADER_H;
		footerBtnY = height - 24;
		msgY = footerBtnY - 11;
		viewportBottom = Math.max(viewportTop + ROW_H, msgY - 2);
		contentTop = viewportTop + 4;
		int contentBottom = contentTop + ROW_COUNT * ROW_H - 4;
		maxScroll = Math.max(0, contentBottom - viewportBottom);

		scrollWidgets.clear();
		scrollBaseY.clear();
		footerButtons.clear();

		providerButton = AimlWidgets.<ProviderChoice>cycleButtonBuilder(c -> Component.literal(c.label), ProviderChoice.OPENAI_COMPATIBLE)
				.withValues(List.of(ProviderChoice.values()))
				.displayOnlyValue()
				.create(0, 0, INPUT_W, INPUT_H, Component.literal("Provider"), (btn, v) -> {
					// 仅一个值，无需处理切换
				});
		addScrollable(providerButton, 0);

		baseUrlBox = new EditBox(font, 0, 0, INPUT_W, INPUT_H, Component.literal("Base URL"));
		baseUrlBox.setMaxLength(512);
		baseUrlBox.setValue(s.baseUrl());
		addScrollable(baseUrlBox, 1);

		apiKeyBox = new EditBox(font, 0, 0, INPUT_W, INPUT_H, Component.literal("API Key"));
		apiKeyBox.setMaxLength(512);
		apiKeyBox.setValue("");
		apiKeyBox.setHint(Component.literal(savedKeyHint()));
		addScrollable(apiKeyBox, 2);

		modelBox = new EditBox(font, 0, 0, INPUT_W, INPUT_H, Component.literal("Model ID"));
		modelBox.setMaxLength(128);
		modelBox.setValue(s.model());
		addScrollable(modelBox, 3);

		temperatureSlider = new TemperatureSlider(0, 0, INPUT_W, INPUT_H, s.temperature());
		addScrollable(temperatureSlider, 4);

		batchBox = new EditBox(font, 0, 0, INPUT_W, INPUT_H, Component.literal("Batch Size"));
		batchBox.setMaxLength(6);
		batchBox.setValue(String.valueOf(s.batchSize()));
		addScrollable(batchBox, 5);

		timeoutBox = new EditBox(font, 0, 0, INPUT_W, INPUT_H, Component.literal("Timeout(s)"));
		timeoutBox.setMaxLength(6);
		timeoutBox.setValue(String.valueOf(s.timeoutSeconds()));
		addScrollable(timeoutBox, 6);

		retryBox = new EditBox(font, 0, 0, INPUT_W, INPUT_H, Component.literal("Retry Count"));
		retryBox.setMaxLength(3);
		retryBox.setValue(String.valueOf(s.maxRetries()));
		addScrollable(retryBox, 7);

		// Phase 5 P6：自动化模式（每次询问 / 自动翻译 / 仅通知），同时作用于新 Mod 与有内容变化的旧 Mod
		automationButton = AimlWidgets.<AutomationMode>cycleButtonBuilder(m -> Component.literal(m.label()), AutomationMode.ASK)
				.withValues(List.of(AutomationMode.values()))
				.displayOnlyValue()
				.create(0, 0, INPUT_W, INPUT_H, Component.literal("自动化模式"), (btn, v) -> {
				});
		automationButton.setValue(s.automationMode() == null ? AutomationMode.ASK : s.automationMode());
		addScrollable(automationButton, 8);

		// 批次并发度（1..8；默认 3）：同一命名空间内同时在途的批次数，越高越快但越容易触发服务商限流
		concurrencyBox = new EditBox(font, 0, 0, INPUT_W, INPUT_H, Component.literal("并发请求数"));
		concurrencyBox.setMaxLength(2);
		concurrencyBox.setValue(String.valueOf(s.concurrency()));
		addScrollable(concurrencyBox, 9);

		int bw = 60;
		int bh = 20;
		int gap = 6;
		testButton = Button.builder(Component.literal("测试连接"), b -> testConnection())
				.bounds(width - (bw * 4 + gap * 3) - 8, footerBtnY, bw, bh).build();
		testButton.active = !testingConnection;
		footerButtons.add(testButton);
		footerButtons.add(Button.builder(Component.literal("保存设置"), b -> saveSettings())
				.bounds(width - (bw * 3 + gap * 2) - 8, footerBtnY, bw, bh).build());
		footerButtons.add(Button.builder(Component.literal("删除凭据"), b -> deleteCredential())
				.bounds(width - (bw * 2 + gap) - 8, footerBtnY, bw, bh).build());
		footerButtons.add(Button.builder(Component.literal("返回"), b -> onClose())
				.bounds(width - bw - 8, footerBtnY, bw, bh).build());
		for (Button b : footerButtons) {
			addRenderableWidget(b);
		}

		scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset));
		applyScroll();
	}

	private void addScrollable(AbstractWidget widget, int row) {
		widget.setX(INPUT_X);
		addRenderableWidget(widget);
		scrollWidgets.add(widget);
		scrollBaseY.add(contentTop + row * ROW_H);
	}

	private void applyScroll() {
		for (int i = 0; i < scrollWidgets.size(); i++) {
			scrollWidgets.get(i).setY(scrollBaseY.get(i) - scrollOffset);
		}
	}

	@Override
	protected boolean onScroll(double mouseX, double mouseY, double scrollY) {
		if (maxScroll > 0 && mouseY >= viewportTop && mouseY <= viewportBottom + 1) {
			int delta = (int) Math.round(-scrollY * 18.0);
			if (delta != 0) {
				int next = Math.max(0, Math.min(maxScroll, scrollOffset + delta));
				if (next != scrollOffset) {
					scrollOffset = next;
					applyScroll();
					return true;
				}
			}
		}
		return false;
	}

	@Override
	protected boolean renderWidgetsFirst() {
		return false; // 本屏在 scissor 视口内自行调用 extractWidgets
	}

	@Override
	protected void renderContent(AimlGraphics g, int mouseX, int mouseY, float partialTick) {
		// 1) 表单滚动区：只渲染视口内（scissor），滚出视口的控件不会画到标题/底栏上
		g.enableScissor(0, viewportTop, width, viewportBottom);
		// 跨版本：AimlScreen 提供 extractWidgets(...) 渲染 Screen 的全部 renderable（低版本带鼠标/partialTick）
		extractWidgets(g, mouseX, mouseY, partialTick); // 所有 renderable 都在这画（底栏按钮在视口外，会被裁掉，稍后手动补画）
		// 纯文案提示（画在标签列下方，不与输入框重叠）：大 batch 在慢模型上更容易超时，超时后会自动拆半重试
		if (scrollWidgets.size() > 7) {
			int batchHintY = scrollBaseY.get(5) + 15 - scrollOffset;
			if (batchHintY >= viewportTop - 2 && batchHintY <= viewportBottom - 8) {
				g.text(font, "慢模型建议 10~20", LABEL_X, batchHintY, 0xFF8899AA);
			}
			int timeoutHintY = scrollBaseY.get(6) + 15 - scrollOffset;
			if (timeoutHintY >= viewportTop - 2 && timeoutHintY <= viewportBottom - 8) {
				g.text(font, "超时自动拆批重试", LABEL_X, timeoutHintY, 0xFF8899AA);
			}
		}
		for (int row = 0; row < ROW_COUNT; row++) {
			int labelY = contentTop + row * ROW_H + 6 - scrollOffset;
			if (labelY >= viewportTop - 2 && labelY <= viewportBottom - 8) {
				g.text(font, LABELS[row], LABEL_X, labelY, 0xFFAAAAAA);
			}
		}
		g.disableScissor();

		// 2) 滚动条（内容超出视口时显示轨道与滑块）
		if (maxScroll > 0) {
			int trackX = width - 7;
			int trackTop = viewportTop + 2;
			int trackBottom = viewportBottom - 2;
			int trackH = Math.max(1, trackBottom - trackTop);
			g.fill(trackX, trackTop, trackX + 3, trackBottom, 0x66FFFFFF);
			int contentH = contentTop + ROW_COUNT * ROW_H - 4 - contentTop;
			int thumbH = Math.max(12, trackH * viewportH() / Math.max(1, contentH));
			int thumbY = trackTop + (trackH - thumbH) * scrollOffset / maxScroll;
			g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, 0xFFCCCCCC);
		}

		// 3) 标题 + 固定底栏按钮
		g.centeredText(font, title, width / 2, 7, 0xFFFFFFFF);
		for (Button b : footerButtons) {
			com.aimodlocalizer.client.version.GuiCompat.renderWidget(b, g, mouseX, mouseY, partialTick);
		}

		// 4) 消息行（固定独立一行，不压任何输入框）；无消息时显示凭据内存提示
		String msg = AimlGuiClient.guiState().message();
		int color;
		if (msg.isEmpty()) {
			boolean persistent = AimlGuiClient.credentialStore().isPersistent();
			boolean hasKey = !AimlGuiClient.apiKey().isEmpty();
			if (persistent && hasKey) {
				msg = "提示：API Key 已用 Windows DPAPI 加密保存（仅当前用户可解密，重启自动读回）";
			} else if (persistent) {
				msg = "提示：未设置 API Key；保存后会用 Windows DPAPI 加密存到本机（仅当前用户可解密）";
			} else {
				msg = "提示：API Key 仅保存在本次运行内存中，重启游戏后需重新输入";
			}
			color = 0xFF888888;
		} else {
			color = AimlGuiClient.guiState().isErrorMessage() ? 0xFFFF5555 : 0xFFFFFF55;
		}
		int msgMaxWidth = Math.max(60, width - 28);
		g.text(font, ModListEntry.trimWithEllipsis(font, msg, msgMaxWidth), LABEL_X, msgY, color);
	}

	private int viewportH() {
		return Math.max(1, viewportBottom - viewportTop);
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		AimlGuiClient.switchScreen(parent);
	}

	// ------------------------------------------------------------------
	// 动作
	// ------------------------------------------------------------------

	/** 表单校验（保存与测试连接共用）；非法时设置红色错误消息并返回 null。 */
	private AiSettingsForm.Parsed parseForm(String prefix) {
		AiSettingsStore.Settings prev = AimlGuiClient.settingsStore().get();
		AiSettingsForm.Parsed p = AiSettingsForm.parse(
				baseUrlBox.getValue(), modelBox.getValue(), temperatureSlider.temperature(),
				batchBox.getValue(), timeoutBox.getValue(), retryBox.getValue(),
				concurrencyBox == null ? null : concurrencyBox.getValue(),
				prev.baseUrl(), prev.model());
		if (!p.ok()) {
			AimlGuiClient.guiState().setError(prefix + p.errorText());
			return null;
		}
		return p;
	}

	private void testConnection() {
		if (testingConnection) {
			return; // 防重入
		}
		AiSettingsForm.Parsed p = parseForm("无法测试连接：");
		if (p == null) {
			return;
		}
		String key = apiKeyBox.getValue();
		if (key == null || key.isBlank()) {
			key = AimlGuiClient.apiKey();
		}
		if (key == null || key.isBlank()) {
			AimlGuiClient.guiState().setError("请先输入 API Key（可仅输入不保存用于测试，或先保存设置）");
			return;
		}
		// p.ok() 保证所有字段合法，构造 AIConfig 不会抛异常
		AIConfig cfg = new AIConfig(AIProviderType.OPENAI, p.baseUrl(), key, p.model(), p.temperature(),
				4096, p.timeoutSeconds(), p.maxRetries(), p.batchSize(), p.concurrency());
		OpenAICompatibleProvider provider = new OpenAICompatibleProvider(cfg.baseUrl(), cfg.apiKey());
		testingConnection = true;
		if (testButton != null) {
			testButton.active = false;
		}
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
			boolean ok = result.success();
			String errorText = ok ? "" : String.valueOf(result.error());
			Minecraft mc = Minecraft.getInstance();
			mc.execute(() -> {
				testingConnection = false;
				if (testButton != null) {
					testButton.active = true;
				}
				if (GuiAccess.screen(mc) != this) {
					return; // 用户已离开本界面，不把过期的测试结果写到别的屏
				}
				if (ok) {
					AimlGuiClient.guiState().setMessage("连接成功");
				} else {
					AimlGuiClient.guiState().setError("连接失败: " + errorText);
				}
			});
		});
	}

	private void saveSettings() {
		AiSettingsForm.Parsed p = parseForm("保存失败：");
		if (p == null) {
			return; // 非法输入：不落盘、不构造 AIConfig
		}
		AiSettingsStore.Settings prev = AimlGuiClient.settingsStore().get();
		AutomationMode mode = automationButton == null ? AutomationMode.ASK
				: (automationButton.getValue() == null ? AutomationMode.ASK : automationButton.getValue());
		AiSettingsStore.Settings s = new AiSettingsStore.Settings(AiSettingsStore.PROVIDER_OPENAI,
				p.baseUrl(), p.model(), p.temperature(), prev.maxTokens(), p.timeoutSeconds(), p.maxRetries(),
				p.batchSize(), mode, p.concurrency());
		AimlGuiClient.settingsStore().save(s);

		String key = apiKeyBox.getValue();
		if (key != null && !key.isBlank()) {
			AimlGuiClient.saveApiKey(key);
			apiKeyBox.setValue("");
			apiKeyBox.setHint(Component.literal(AimlGuiClient.credentialStore().isPersistent() ? "已加密保存，输入覆盖" : "已保存，输入覆盖"));
		}
		boolean active = AimlGuiClient.isTranslationActive();
		AimlGuiClient.guiState().setMessage(active
				? "设置已保存（正在进行的任务仍使用旧设置，新设置将在下一次任务生效）"
				: "设置已保存");
		// P6：切到「自动翻译」保存后若有待处理 Mod 且有 key → 立即按增量流程处理（无 key 时编排器降级为仅通知）
		if (mode == AutomationMode.AUTO_TRANSLATE) {
			ScanResult sr = AimlGuiClient.scanResult();
			Minecraft mc = Minecraft.getInstance();
			if (sr != null && mc != null) {
				AimlGuiClient.runAutomation(mc, sr);
			}
		}
	}

	private static String savedKeyHint() {
		boolean has = !AimlGuiClient.apiKey().isEmpty();
		if (!has) {
			return "未设置";
		}
		return AimlGuiClient.credentialStore().isPersistent() ? "已加密保存，输入覆盖" : "已保存，输入覆盖";
	}

	private void deleteCredential() {
		AimlGuiClient.clearApiKey();
		apiKeyBox.setValue("");
		apiKeyBox.setHint(Component.literal("未设置"));
		AimlGuiClient.guiState().setMessage(AimlGuiClient.credentialStore().isPersistent()
				? "凭据已从本机加密文件删除（重启后需重新输入）"
				: "凭据已从内存删除（重启后需重新输入）");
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
