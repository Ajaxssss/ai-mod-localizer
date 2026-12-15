package com.aimodlocalizer.gui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aimodlocalizer.ai.AIConfig;
import com.aimodlocalizer.ai.AIProviderType;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.aimodlocalizer.gui.AutomationMode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link AiSettingsStore} 的 round-trip 与「JSON 绝不含 apiKey」测试。 */
class AiSettingsStoreTest {

	@Test
	void roundTrip(@TempDir Path dir) {
		Path file = dir.resolve("ai_config.json");
		AiSettingsStore store = AiSettingsStore.load(file);
		AiSettingsStore.Settings s = new AiSettingsStore.Settings("OPENAI", "https://api.deepseek.com", "deepseek-chat",
				0.7, 2048, 45, 3, 20);
		store.save(s);
		assertTrue(Files.isRegularFile(file));

		AiSettingsStore reloaded = AiSettingsStore.load(file);
		assertEquals(s, reloaded.get());
	}

	@Test
	void jsonContainsNoApiKeyField(@TempDir Path dir) {
		Path file = dir.resolve("ai_config.json");
		AiSettingsStore store = AiSettingsStore.load(file);
		AiSettingsStore.Settings s = new AiSettingsStore.Settings("OPENAI", "https://api.deepseek.com", "deepseek-chat",
				0.3, 4096, 60, 2, 50);

		String json = store.toJson(s);
		assertFalse(json.toLowerCase().contains("apikey"), "toJson 不得含 apiKey 字段: " + json);
		assertFalse(json.contains("secret"), "不应含任何密钥字段");

		store.save(s);
		try {
			String fileText = Files.readString(file);
			assertFalse(fileText.toLowerCase().contains("apikey"), "落盘 JSON 不得含 apiKey 字段");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@Test
	void defaultsAreSane() {
		AiSettingsStore.Settings d = AiSettingsStore.Settings.defaults();
		assertEquals("OPENAI", d.provider());
		assertEquals(60, d.timeoutSeconds());
		assertEquals(2, d.maxRetries());
		assertEquals(50, d.batchSize());
		assertEquals(0.3, d.temperature(), 1e-9);
	}

	@Test
	void missingFileFallsBackToDefaults(@TempDir Path dir) {
		AiSettingsStore store = AiSettingsStore.load(dir.resolve("nope.json"));
		assertEquals(AiSettingsStore.Settings.defaults(), store.get());
	}

	// ------------------------------------------------------------------
	// R1：坏配置兜底（旧坏文件 / 非法构造值绝不能穿透到 AIConfig 抛异常）
	// ------------------------------------------------------------------

	@Test
	void corruptOutOfRangeFileIsClampedOnLoadAndAIConfigDoesNotThrow(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("ai_config.json");
		// 模拟旧版/手改坏掉的配置文件：provider 不支持、空 URL/模型、温度越界、maxTokens/timeout/batchSize/retries 非法
		Files.writeString(file, "{\"provider\":\"GEMINI\",\"baseUrl\":\"  \",\"model\":\"\",\"temperature\":9.5,"
				+ "\"maxTokens\":0,\"timeoutSeconds\":-3,\"maxRetries\":-1,\"batchSize\":0}");
		AiSettingsStore store = AiSettingsStore.load(file);
		AiSettingsStore.Settings s = store.get();
		assertEquals("OPENAI", s.provider(), "未实现的 provider 应归一化为唯一受支持的 OPENAI");
		assertEquals(AiSettingsStore.DEFAULT_BASE_URL, s.baseUrl());
		assertEquals(AiSettingsStore.DEFAULT_MODEL, s.model());
		assertEquals(0.3, s.temperature(), 1e-9);
		assertEquals(4096, s.maxTokens());
		assertEquals(60, s.timeoutSeconds());
		assertEquals(0, s.maxRetries());
		assertEquals(50, s.batchSize());
		// 关键：用加载出的坏文件配置构造 AIConfig 不得抛 IllegalArgumentException（R1 崩溃点）
		AIConfig cfg = new AIConfig(AIProviderType.OPENAI, s.baseUrl(), "", s.model(), s.temperature(),
				s.maxTokens(), s.timeoutSeconds(), s.maxRetries(), s.batchSize());
		assertEquals("deepseek-chat", cfg.model());
	}

	@Test
	void invalidValuesAreClampedBySettingsConstructorAndOnSave(@TempDir Path dir) {
		AiSettingsStore store = AiSettingsStore.load(dir.resolve("ai_config.json"));
		AiSettingsStore.Settings bad = new AiSettingsStore.Settings("ANTHROPIC", "", "", Double.NaN, -1, 0, -5, 0);
		assertEquals("OPENAI", bad.provider());
		assertEquals(0.3, bad.temperature(), 1e-9);
		assertEquals(4096, bad.maxTokens());
		assertEquals(60, bad.timeoutSeconds());
		assertEquals(0, bad.maxRetries());
		assertEquals(50, bad.batchSize());

		store.save(bad);
		AiSettingsStore reopened = AiSettingsStore.load(dir.resolve("ai_config.json"));
		assertEquals(bad, reopened.get());
		// 落盘内容也是夹紧后的合法值，而不是原始非法输入
		assertTrue(store.toJson(bad).contains("\"batchSize\": 50"), store.toJson(bad));
	}

	@Test
	void oversizedValuesAreClampedToUpperLimits() {
		AiSettingsStore.Settings s = new AiSettingsStore.Settings("OPENAI", "https://x.example", "m", 2.0,
				99_999_999, 99_999, 999, 99_999);
		assertEquals(AiSettingsStore.MAX_TOKENS_LIMIT, s.maxTokens());
		assertEquals(AiSettingsStore.MAX_TIMEOUT_SECONDS, s.timeoutSeconds());
		assertEquals(AiSettingsStore.MAX_RETRIES_LIMIT, s.maxRetries());
		assertEquals(AiSettingsStore.MAX_BATCH_SIZE, s.batchSize());
	}

	@Test
	void brokenJsonFallsBackToDefaults(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("ai_config.json");
		Files.writeString(file, "{ broken json !!");
		assertEquals(AiSettingsStore.Settings.defaults(), AiSettingsStore.load(file).get());
	}

	@Test
	void automationModeDefaultsToAskWhenMissingFromOldConfig(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("ai_config.json");
		// 旧版（Phase 4）配置没有 automationMode 字段 → 缺字段回落默认 ASK
		Files.writeString(file, "{\"provider\":\"OPENAI\",\"baseUrl\":\"https://api.deepseek.com\",\"model\":\"deepseek-chat\","
				+ "\"temperature\":0.3,\"maxTokens\":4096,\"timeoutSeconds\":60,\"maxRetries\":2,\"batchSize\":50}");
		AiSettingsStore.Settings s = AiSettingsStore.load(file).get();
		assertEquals(AutomationMode.ASK, s.automationMode());
		assertEquals(AutomationMode.ASK, AiSettingsStore.Settings.defaults().automationMode(), "默认必须是最保守的每次询问");
	}

	@Test
	void automationModePersistsAcrossReload(@TempDir Path dir) {
		Path file = dir.resolve("ai_config.json");
		AiSettingsStore store = AiSettingsStore.load(file);
		store.save(new AiSettingsStore.Settings("OPENAI", "https://api.deepseek.com", "deepseek-chat", 0.3,
				4096, 60, 2, 50, AutomationMode.AUTO_TRANSLATE));
		assertEquals(AutomationMode.AUTO_TRANSLATE, AiSettingsStore.load(file).get().automationMode());
		store.save(new AiSettingsStore.Settings("OPENAI", "https://api.deepseek.com", "deepseek-chat", 0.3,
				4096, 60, 2, 50, AutomationMode.NOTIFY_ONLY));
		assertEquals(AutomationMode.NOTIFY_ONLY, AiSettingsStore.load(file).get().automationMode());
	}

	@Test
	void concurrencyDefaultsToThreeWhenMissingFromOldConfigAndClamps(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("ai_config.json");
		// 旧配置（无 concurrency 字段 / 且无 automationMode）→ 并发度回落默认 3
		Files.writeString(file, "{\"provider\":\"OPENAI\",\"baseUrl\":\"https://api.deepseek.com\",\"model\":\"deepseek-chat\","
				+ "\"temperature\":0.3,\"maxTokens\":4096,\"timeoutSeconds\":60,\"maxRetries\":2,\"batchSize\":50}");
		assertEquals(3, AiSettingsStore.load(file).get().concurrency());
		assertEquals(3, AiSettingsStore.Settings.defaults().concurrency());

		// 越界夹紧：<1（含旧配置缺失→Gson 给 0）回落默认 3；上限夹紧到 8
		assertEquals(3, new AiSettingsStore.Settings("OPENAI", "https://x.example", "m", 0.3, 4096, 60, 2, 50, AutomationMode.ASK, 0).concurrency());
		assertEquals(3, new AiSettingsStore.Settings("OPENAI", "https://x.example", "m", 0.3, 4096, 60, 2, 50, AutomationMode.ASK, -4).concurrency());
		assertEquals(8, new AiSettingsStore.Settings("OPENAI", "https://x.example", "m", 0.3, 4096, 60, 2, 50, AutomationMode.ASK, 77).concurrency());
		assertEquals(6, new AiSettingsStore.Settings("OPENAI", "https://x.example", "m", 0.3, 4096, 60, 2, 50, AutomationMode.ASK, 6).concurrency());
		assertEquals(1, new AiSettingsStore.Settings("OPENAI", "https://x.example", "m", 0.3, 4096, 60, 2, 50, AutomationMode.ASK, 1).concurrency());

		// 落盘后重新加载保持
		AiSettingsStore store = AiSettingsStore.load(dir.resolve("c.json"));
		store.save(new AiSettingsStore.Settings("OPENAI", "https://api.deepseek.com", "deepseek-chat", 0.3, 4096, 60, 2, 50, AutomationMode.ASK, 5));
		assertEquals(5, AiSettingsStore.load(dir.resolve("c.json")).get().concurrency());
		assertTrue(store.toJson(store.get()).contains("\"concurrency\": 5"), store.toJson(store.get()));
	}
}
