package com.aimodlocalizer.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link AIConfig} 默认值与脱敏测试。 */
class AIConfigTest {

	@Test
	void toStringRedactsApiKey() {
		AIConfig config = AIConfig.defaults(AIProviderType.OPENAI, "https://api.openai.com/v1", "sk-secret-123", "gpt-4o-mini");
		String text = config.toString();
		assertFalse(text.contains("sk-secret-123"), "toString 不得泄露 API key: " + text);
		assertTrue(text.contains("<redacted>"));
	}

	@Test
	void defaultsPopulateSaneValuesAndNormalizeBaseUrl() {
		AIConfig config = AIConfig.defaults(AIProviderType.OPENAI, "https://example.com/v1/", "k", "m");
		assertEquals(AIProviderType.OPENAI, config.provider());
		assertEquals("https://example.com/v1", config.baseUrl());
		assertEquals(50, config.batchSize());
		assertEquals(2, config.maxRetries());
		assertEquals(60, config.timeoutSeconds());
		assertEquals(0.3, config.temperature(), 1e-9);
		assertEquals(4096, config.maxTokens());
	}
}
