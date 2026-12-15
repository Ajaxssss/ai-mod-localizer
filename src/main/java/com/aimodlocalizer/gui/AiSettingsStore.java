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
 * <p>不依赖 Minecraft，可单测。</p>
 */
public final class AiSettingsStore {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/**
	 * 非敏感 AI 配置（不可变）。provider 用 {@code AIProviderType} 的名字（如 {@code OPENAI}）表示。
	 */
	public record Settings(
			String provider,
			String baseUrl,
			String model,
			double temperature,
			int maxTokens,
			int timeoutSeconds,
			int maxRetries,
			int batchSize) {

		public Settings {
			provider = provider == null || provider.isBlank() ? "OPENAI" : provider;
			baseUrl = baseUrl == null ? "" : baseUrl;
			model = model == null ? "" : model;
		}

		public static Settings defaults() {
			return new Settings("OPENAI", "https://api.deepseek.com", "deepseek-chat", 0.3, 4096, 60, 2, 50);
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

	/** 从指定文件加载（文件不存在则用默认值）。 */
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

	/** 保存（更新内存并落盘）。 */
	public void save(Settings settings) {
		this.current = settings == null ? Settings.defaults() : settings;
		persist();
	}

	/** 序列化（供测试断言不含 apiKey）。 */
	public String toJson(Settings settings) {
		return GSON.toJson(settings == null ? Settings.defaults() : settings);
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
			return s == null ? Settings.defaults() : s;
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
