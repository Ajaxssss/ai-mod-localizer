package com.aimodlocalizer.gui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 非敏感 AI 配置落盘（{@code config/ai_mod_localizer/ai_config.json}）。
 *
 * <p><b>绝不包含 apiKey</b>：{@link Settings} record 根本没有 apiKey 字段，序列化输出物理上不可能出现明文 key。
 * apiKey 由 {@code CredentialStore} 单独保存（会话内内存，不落盘）。</p>
 *
 * <p><b>值域不变量</b>：{@link Settings} 紧凑构造器对所有数值/字符串做夹紧与兜底（temperature ∈ [0,2]，maxTokens ≥ 1，
 * timeoutSeconds ∈ [1,3600]，maxRetries ∈ [0,20]，batchSize ∈ [1,1000]，provider 固定为唯一受支持的 {@code OPENAI}，
 * baseUrl/model 为空时回落默认值）。因此无论是旧版本写坏的配置文件（如 batchSize=0、负数超时、NaN 温度）还是外部直接
 * 构造的非法值，都不可能让 {@code new AIConfig(...)} 抛 {@link IllegalArgumentException} 使渲染线程崩溃。</p>
 *
 * <p>不依赖 Minecraft，可单测。</p>
 */
public final class AiSettingsStore {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** 唯一受支持的 provider 标识（OpenAI 兼容协议；其余 provider 未实现，不对外暴露选择）。 */
	public static final String PROVIDER_OPENAI = "OPENAI";
	public static final String DEFAULT_BASE_URL = "https://api.deepseek.com";
	public static final String DEFAULT_MODEL = "deepseek-chat";
	public static final int MAX_TOKENS_LIMIT = 1_000_000;
	public static final int MAX_TIMEOUT_SECONDS = 3600;
	public static final int MAX_RETRIES_LIMIT = 20;
	public static final int MAX_BATCH_SIZE = 1000;
	/** 批次并发度（同一命名空间内同时在途的批次数）：默认 3，范围 1..8。 */
	public static final int DEFAULT_CONCURRENCY = 3;
	public static final int MIN_CONCURRENCY = 1;
	public static final int MAX_CONCURRENCY = 8;

	/**
	 * 非敏感 AI 配置（不可变且始终落在合法值域内）。
	 */
	public record Settings(
			String provider,
			String baseUrl,
			String model,
			double temperature,
			int maxTokens,
			int timeoutSeconds,
			int maxRetries,
			int batchSize,
			AutomationMode automationMode,
			int concurrency) {

		/** 兼容 Phase 4 的 8 参构造：自动化模式默认「每次询问」（ASK），并发度默认 3。 */
		public Settings(String provider, String baseUrl, String model, double temperature, int maxTokens,
				int timeoutSeconds, int maxRetries, int batchSize) {
			this(provider, baseUrl, model, temperature, maxTokens, timeoutSeconds, maxRetries, batchSize,
					AutomationMode.ASK, DEFAULT_CONCURRENCY);
		}

		/** 兼容 Phase 5 的 9 参构造：并发度默认 3。 */
		public Settings(String provider, String baseUrl, String model, double temperature, int maxTokens,
				int timeoutSeconds, int maxRetries, int batchSize, AutomationMode automationMode) {
			this(provider, baseUrl, model, temperature, maxTokens, timeoutSeconds, maxRetries, batchSize,
					automationMode, DEFAULT_CONCURRENCY);
		}

		/** 紧凑构造器：对全部字段做夹紧/兜底，保证实例始终处于合法值域。 */
		public Settings {
			provider = PROVIDER_OPENAI; // 目前仅 OpenAI 兼容可用，保存/加载时统一归一化
			baseUrl = normalizeBaseUrl(baseUrl);
			model = model == null || model.isBlank() ? DEFAULT_MODEL : model.trim();
			temperature = Double.isNaN(temperature) || temperature < 0.0 || temperature > 2.0
					? 0.3 : temperature;
			maxTokens = maxTokens < 1 ? 4096 : Math.min(maxTokens, MAX_TOKENS_LIMIT);
			timeoutSeconds = timeoutSeconds < 1 ? 60 : Math.min(timeoutSeconds, MAX_TIMEOUT_SECONDS);
			maxRetries = maxRetries < 0 ? 0 : Math.min(maxRetries, MAX_RETRIES_LIMIT);
			batchSize = batchSize < 1 ? 50 : Math.min(batchSize, MAX_BATCH_SIZE);
			automationMode = automationMode == null ? AutomationMode.ASK : automationMode; // 缺字段/旧配置 → 默认每次询问
			// 旧配置文件没有 concurrency 字段 → Gson 给 0 → 回落默认 3；越界夹紧到 1..8
			concurrency = concurrency < MIN_CONCURRENCY ? DEFAULT_CONCURRENCY : Math.min(concurrency, MAX_CONCURRENCY);
		}

		public static Settings defaults() {
			return new Settings(PROVIDER_OPENAI, DEFAULT_BASE_URL, DEFAULT_MODEL, 0.3, 4096, 60, 2, 50,
					AutomationMode.ASK, DEFAULT_CONCURRENCY);
		}
	}

	private final Path file;
	private volatile Settings current;

	/**
	 * @param file 落盘文件；{@code null} 表示纯内存（不落盘，测试用）
	 */
	public AiSettingsStore(Path file) {
		this.file = file;
		this.current = loadFromFile();
	}

	/** 从指定文件加载（文件不存在/损坏/越界均兜底为默认或夹紧后的值）。 */
	public static AiSettingsStore load(Path file) {
		return new AiSettingsStore(file);
	}

	/** 纯内存实例（不落盘，测试用）。 */
	public static AiSettingsStore inMemory() {
		return new AiSettingsStore(null);
	}

	public Settings get() {
		return current;
	}

	/** 保存（规范化后更新内存并落盘）。 */
	public void save(Settings settings) {
		this.current = settings == null ? Settings.defaults() : settings;
		persist();
	}

	/** 序列化（供测试断言不含 apiKey）。 */
	public String toJson(Settings settings) {
		return GSON.toJson(settings == null ? Settings.defaults() : settings);
	}

	// ------------------------------------------------------------------
	// 规范化
	// ------------------------------------------------------------------

	private static String normalizeBaseUrl(String baseUrl) {
		if (baseUrl == null) {
			return DEFAULT_BASE_URL;
		}
		String trimmed = baseUrl.trim();
		if (trimmed.isEmpty()) {
			return DEFAULT_BASE_URL;
		}
		while (trimmed.endsWith("/")) {
			trimmed = trimmed.substring(0, trimmed.length() - 1);
		}
		if (trimmed.isEmpty() || trimmed.equals("http:") || trimmed.equals("https:")) {
			return DEFAULT_BASE_URL;
		}
		return trimmed;
	}

	// ------------------------------------------------------------------
	// 落盘
	// ------------------------------------------------------------------

	private Settings loadFromFile() {
		if (file == null || !Files.isRegularFile(file)) {
			return Settings.defaults();
		}
		try {
			String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
			Settings s = GSON.fromJson(text, Settings.class);
			return s == null ? Settings.defaults() : s; // 反序列化经紧凑构造器夹紧，坏值不会穿透
		} catch (RuntimeException | IOException ignored) {
			return Settings.defaults();
		}
	}

	private void persist() {
		if (file == null) {
			return;
		}
		try {
			Path parent = file.toAbsolutePath().getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			Files.write(file, toJson(current).getBytes(StandardCharsets.UTF_8));
		} catch (IOException ignored) {
			// 写失败不影响会话内行为
		}
	}
}
