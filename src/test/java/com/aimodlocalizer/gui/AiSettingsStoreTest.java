package com.aimodlocalizer.gui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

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
}
