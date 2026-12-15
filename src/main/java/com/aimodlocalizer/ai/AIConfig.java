package com.aimodlocalizer.ai;

import java.util.Objects;

/**
 * AI 翻译引擎配置（纯数据，不可变）。
 *
 * <p><b>安全约定</b>：{@link #apiKey()} 是敏感凭据，{@link #toString()} 已将其脱敏为 {@code <redacted>}，
 * 任何日志/调试输出都不得直接打印 {@code apiKey()}；生产环境应通过 {@link CredentialStore} 读写，不要写进
 * 明文 JSON 配置。</p>
 *
 * @param provider        提供商类型
 * @param baseUrl         兼容端点根地址（末尾斜杠会被去掉），例如 {@code https://api.openai.com/v1}
 * @param apiKey          API 密钥（可为空串；测试/本地 mock 场景允许为空）
 * @param model           模型名，例如 {@code gpt-4o-mini}
 * @param temperature     采样温度（0.0 ~ 2.0）
 * @param maxTokens       单次响应最大 token 数
 * @param timeoutSeconds  单次请求超时（秒）
 * @param maxRetries      校验失败 / 网络失败后的最大重试次数（0 表示不重试）
 * @param batchSize       每个批次送入模型的条目数量
 */
public record AIConfig(
		AIProviderType provider,
		String baseUrl,
		String apiKey,
		String model,
		double temperature,
		int maxTokens,
		int timeoutSeconds,
		int maxRetries,
		int batchSize) {

	public static final double DEFAULT_TEMPERATURE = 0.3;
	public static final int DEFAULT_MAX_TOKENS = 4096;
	public static final int DEFAULT_TIMEOUT_SECONDS = 60;
	public static final int DEFAULT_MAX_RETRIES = 2;
	public static final int DEFAULT_BATCH_SIZE = 50;

	public AIConfig {
		Objects.requireNonNull(provider, "provider");
		baseUrl = normalizeBaseUrl(baseUrl);
		apiKey = apiKey == null ? "" : apiKey;
		model = model == null ? "" : model;
		if (temperature < 0 || temperature > 2) {
			throw new IllegalArgumentException("temperature 必须在 0.0 ~ 2.0 之间: " + temperature);
		}
		if (maxTokens < 1) {
			throw new IllegalArgumentException("maxTokens 必须 >= 1: " + maxTokens);
		}
		if (timeoutSeconds < 1) {
			throw new IllegalArgumentException("timeoutSeconds 必须 >= 1: " + timeoutSeconds);
		}
		if (maxRetries < 0) {
			throw new IllegalArgumentException("maxRetries 必须 >= 0: " + maxRetries);
		}
		if (batchSize < 1) {
			throw new IllegalArgumentException("batchSize 必须 >= 1: " + batchSize);
		}
	}

	/** 用默认 temperature / maxTokens / timeout / maxRetries / batchSize 构造配置。 */
	public static AIConfig defaults(AIProviderType provider, String baseUrl, String apiKey, String model) {
		return new AIConfig(provider, baseUrl, apiKey, model,
				DEFAULT_TEMPERATURE, DEFAULT_MAX_TOKENS, DEFAULT_TIMEOUT_SECONDS, DEFAULT_MAX_RETRIES, DEFAULT_BATCH_SIZE);
	}

	private static String normalizeBaseUrl(String baseUrl) {
		if (baseUrl == null) {
			return "";
		}
		String trimmed = baseUrl.trim();
		while (trimmed.endsWith("/")) {
			trimmed = trimmed.substring(0, trimmed.length() - 1);
		}
		return trimmed;
	}

	@Override
	public String toString() {
		return "AIConfig{provider=" + provider
				+ ", baseUrl=" + baseUrl
				+ ", apiKey=" + (apiKey == null || apiKey.isEmpty() ? "<empty>" : "<redacted>")
				+ ", model=" + model
				+ ", temperature=" + temperature
				+ ", maxTokens=" + maxTokens
				+ ", timeoutSeconds=" + timeoutSeconds
				+ ", maxRetries=" + maxRetries
				+ ", batchSize=" + batchSize
				+ "}";
	}
}
