package com.aimodlocalizer.ai;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link TranslationCache} 的命中/失效/手工保护/序列化口径测试。 */
class TranslationCacheTest {

	private static final String MOD = "mymod";
	private static final String NS = "mymod";
	private static final String LANG = "zh_cn";
	private static final String MODEL = "gpt-4o-mini";
	private static final String PROMPT = PromptRules.PROMPT_VERSION;

	@Test
	void skipsAlreadyTranslated() {
		TranslationCache cache = new TranslationCache();
		cache.put(MOD, NS, "item.apple", "Apple", LANG, MODEL, PROMPT, "苹果");
		assertEquals(Optional.of("苹果"), cache.get(MOD, NS, "item.apple", "Apple", LANG, MODEL, PROMPT));
	}

	@Test
	void sourceChangeCausesRetranslation() {
		TranslationCache cache = new TranslationCache();
		cache.put(MOD, NS, "msg", "Hello", LANG, MODEL, PROMPT, "你好");
		assertTrue(cache.get(MOD, NS, "msg", "Hello", LANG, MODEL, PROMPT).isPresent());
		// 英文源变了 → miss（需重译）
		assertFalse(cache.get(MOD, NS, "msg", "Hello world", LANG, MODEL, PROMPT).isPresent());
	}

	@Test
	void modelChangeIsSeparateSlot() {
		TranslationCache cache = new TranslationCache();
		cache.put(MOD, NS, "k", "Apple", LANG, MODEL, PROMPT, "苹果");
		assertTrue(cache.get(MOD, NS, "k", "Apple", LANG, MODEL, PROMPT).isPresent());
		// 不同模型 → 独立缓存槽，互不污染
		assertFalse(cache.get(MOD, NS, "k", "Apple", LANG, "gpt-5", PROMPT).isPresent());
	}

	@Test
	void manualEditIsProtectedFromAiOverwrite() {
		TranslationCache cache = new TranslationCache();
		cache.markManualLocked(MOD, NS, "k", "Apple", LANG, MODEL, PROMPT, "手工译文");
		// AI 试图覆盖 → 被忽略
		cache.put(MOD, NS, "k", "Apple", LANG, MODEL, PROMPT, "AI译文");
		assertEquals(Optional.of("手工译文"), cache.get(MOD, NS, "k", "Apple", LANG, MODEL, PROMPT));
		assertTrue(cache.isManualLocked(MOD, NS, "k", LANG, MODEL, PROMPT));
	}

	@Test
	void manualEditSurvivesSourceChange() {
		TranslationCache cache = new TranslationCache();
		cache.markManualLocked(MOD, NS, "k", "Apple", LANG, MODEL, PROMPT, "手工译文");
		// 源变化也不覆盖手工译文
		assertEquals(Optional.of("手工译文"), cache.get(MOD, NS, "k", "Apple 2", LANG, MODEL, PROMPT));
	}

	@Test
	void serializationRoundTrip() throws IOException {
		TranslationCache cache = new TranslationCache();
		cache.put(MOD, NS, "k1", "One", LANG, MODEL, PROMPT, "一");
		cache.put(MOD, NS, "k2", "Two", LANG, MODEL, PROMPT, "二");
		cache.markManualLocked(MOD, NS, "k3", "Three", LANG, MODEL, PROMPT, "三");

		Path tmp = Files.createTempFile("aiml-cache", ".json");
		try {
			cache.save(tmp);
			TranslationCache loaded = TranslationCache.load(tmp);
			assertEquals(3, loaded.size());
			assertEquals(Optional.of("一"), loaded.get(MOD, NS, "k1", "One", LANG, MODEL, PROMPT));
			assertEquals(Optional.of("三"), loaded.get(MOD, NS, "k3", "Three", LANG, MODEL, PROMPT));
			assertTrue(loaded.isManualLocked(MOD, NS, "k3", LANG, MODEL, PROMPT));
			// JSON 里不含英文值之外的敏感信息；反序列化后源 hash 可重算并保持命中
			assertEquals(Optional.of("二"), loaded.get(MOD, NS, "k2", "Two", LANG, MODEL, PROMPT));
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	@Test
	void corruptJsonLoadsAsEmpty() throws IOException {
		Path tmp = Files.createTempFile("aiml-cache-bad", ".json");
		try {
			Files.writeString(tmp, "not json");
			TranslationCache loaded = TranslationCache.load(tmp);
			assertEquals(0, loaded.size());
		} finally {
			Files.deleteIfExists(tmp);
		}
	}
}
