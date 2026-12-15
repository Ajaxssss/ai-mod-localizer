package com.aimodlocalizer.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link AiSettingsForm} 表单校验/解析测试（R1：非法值必须被拦截，绝不能传进 AIConfig 抛异常）。 */
class AiSettingsFormTest {

	private static final String URL = "https://api.deepseek.com";
	private static final String MODEL = "deepseek-chat";

	@Test
	void validFormParsesSuccessfully() {
		AiSettingsForm.Parsed p = AiSettingsForm.parse(" https://api.example.com/v1/ ", "my-model", 0.7,
				"20", "45", "3", URL, MODEL);
		assertTrue(p.ok(), "errors=" + p.errors());
		assertTrue(p.errors().isEmpty());
		assertEquals("https://api.example.com/v1/", p.baseUrl());
		assertEquals("my-model", p.model());
		assertEquals(0.7, p.temperature(), 1e-9);
		assertEquals(20, p.batchSize());
		assertEquals(45, p.timeoutSeconds());
		assertEquals(3, p.maxRetries());
	}

	@Test
	void blankFieldsFallBackToPreviousValues() {
		AiSettingsForm.Parsed p = AiSettingsForm.parse("   ", "", 0.3, "50", "60", "2", URL, MODEL);
		assertTrue(p.ok(), "errors=" + p.errors());
		assertEquals(URL, p.baseUrl());
		assertEquals(MODEL, p.model());
	}

	@Test
	void blankWhenNoPreviousValueIsError() {
		AiSettingsForm.Parsed p = AiSettingsForm.parse("", "", 0.3, "50", "60", "2", "", "");
		assertFalse(p.ok());
		String text = p.errorText();
		assertTrue(text.contains("Base URL"), text);
		assertTrue(text.contains("Model ID"), text);
	}

	@Test
	void nonIntegerBatchTimeoutRetryAreRejected() {
		AiSettingsForm.Parsed p = AiSettingsForm.parse(URL, MODEL, 0.3, "abc", "", "1.5", URL, MODEL);
		assertFalse(p.ok());
		// 三项都必须报错，而不是遇错即停或静默回落
		assertTrue(p.errors().size() >= 3, "errors=" + p.errors());
		assertTrue(p.errorText().contains("Batch Size"), p.errorText());
		assertTrue(p.errorText().contains("Timeout(s)"), p.errorText());
		assertTrue(p.errorText().contains("Retry Count"), p.errorText());
	}

	@Test
	void outOfRangeValuesAreRejected() {
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "0", "60", "2", URL, MODEL), "Batch Size");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "1001", "60", "2", URL, MODEL), "Batch Size");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "0", "2", URL, MODEL), "Timeout(s)");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "3601", "2", URL, MODEL), "Timeout(s)");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "-1", URL, MODEL), "Retry Count");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "21", URL, MODEL), "Retry Count");
	}

	@Test
	void invalidTemperatureBaseUrlModelAreRejected() {
		assertErrors(AiSettingsForm.parse(URL, MODEL, 2.5, "50", "60", "2", URL, MODEL), "Temperature");
		assertErrors(AiSettingsForm.parse(URL, MODEL, Double.NaN, "50", "60", "2", URL, MODEL), "Temperature");
		assertErrors(AiSettingsForm.parse("ftp://example.com", MODEL, 0.3, "50", "60", "2", URL, MODEL), "Base URL");
		assertErrors(AiSettingsForm.parse("https://", MODEL, 0.3, "50", "60", "2", URL, MODEL), "Base URL");
		assertErrors(AiSettingsForm.parse("https://exa mple.com", MODEL, 0.3, "50", "60", "2", URL, MODEL), "Base URL");
		assertErrors(AiSettingsForm.parse(URL, "bad model", 0.3, "50", "60", "2", URL, MODEL), "Model ID");
	}

	@Test
	void parsedValuesStaySafeWhenErrorsExist() {
		// 即使全部非法，返回的兜底数值也在合法范围内，调用方万一误用也不会触发 AIConfig 异常
		AiSettingsForm.Parsed p = AiSettingsForm.parse("ftp://x", "", Double.NaN, "0", "0", "-5", "", "");
		assertFalse(p.ok());
		assertEquals(0.3, p.temperature(), 1e-9);
		assertEquals(50, p.batchSize());
		assertEquals(60, p.timeoutSeconds());
		assertEquals(0, p.maxRetries());
		assertEquals(AiSettingsStore.DEFAULT_BASE_URL, p.baseUrl());
		assertEquals(AiSettingsStore.DEFAULT_MODEL, p.model());
	}

	private static void assertErrors(AiSettingsForm.Parsed p, String label) {
		assertFalse(p.ok(), "应校验失败: " + label);
		assertTrue(p.errorText().contains(label), "errors 应包含 " + label + "，实际: " + p.errors());
	}

	// ------------------------------------------------------------------
	// 并发请求数（1..8；默认 3）
	// ------------------------------------------------------------------

	@Test
	void concurrencyFieldIsValidatedAndParsed() {
		AiSettingsForm.Parsed ok = AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "2", "6", URL, MODEL);
		assertTrue(ok.ok(), "errors=" + ok.errors());
		assertEquals(6, ok.concurrency());

		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "2", "0", URL, MODEL), "并发请求数");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "2", "9", URL, MODEL), "并发请求数");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "2", "abc", URL, MODEL), "并发请求数");
		assertErrors(AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "2", "", URL, MODEL), "并发请求数");

		// 旧 8 参签名：并发度回落默认 3，仍 ok
		AiSettingsForm.Parsed legacy = AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "2", URL, MODEL);
		assertTrue(legacy.ok());
		assertEquals(3, legacy.concurrency());
		// 非法时兜底值安全（默认 3）
		AiSettingsForm.Parsed bad = AiSettingsForm.parse(URL, MODEL, 0.3, "50", "60", "2", "99", URL, MODEL);
		assertEquals(3, bad.concurrency());
	}
}
