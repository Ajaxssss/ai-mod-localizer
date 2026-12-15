package com.aimodlocalizer.gui;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 设置表单的纯校验/解析逻辑（不依赖 Minecraft，可单测）。
 *
 * <p>GUI 中 Batch Size / Timeout(s) / Retry Count 是自由文本输入框，<b>绝不能</b>把解析失败或越界的值直接塞进
 * {@code new AIConfig(...)}（其会抛 {@link IllegalArgumentException}，若发生在按钮回调即渲染线程崩溃，
 * 若先落盘则后续每次构建 manager 都会崩）。本类在构造任何配置对象前先收集全部错误：
 * 只要有错误就返回非空 {@link Parsed#errors()}，调用方应显示红色错误提示并且不落盘、不发起连接测试/翻译。</p>
 */
public final class AiSettingsForm {

	public static final int MIN_BATCH_SIZE = 1;
	public static final int MAX_BATCH_SIZE = AiSettingsStore.MAX_BATCH_SIZE;
	public static final int MIN_TIMEOUT_SECONDS = 1;
	public static final int MAX_TIMEOUT_SECONDS = AiSettingsStore.MAX_TIMEOUT_SECONDS;
	public static final int MIN_RETRIES = 0;
	public static final int MAX_RETRIES = AiSettingsStore.MAX_RETRIES_LIMIT;
	public static final int MIN_CONCURRENCY = AiSettingsStore.MIN_CONCURRENCY;
	public static final int MAX_CONCURRENCY = AiSettingsStore.MAX_CONCURRENCY;

	/**
	 * 解析结果。{@code ok()==false} 时数值字段为安全的兜底值（不会越界），但调用方不应使用它们去保存/联网。
	 */
	public record Parsed(
			String baseUrl,
			String model,
			double temperature,
			int batchSize,
			int timeoutSeconds,
			int maxRetries,
			int concurrency,
			List<String> errors) {

		public Parsed {
			errors = errors == null ? List.of() : List.copyOf(errors);
		}

		public boolean ok() {
			return errors.isEmpty();
		}

		/** 所有错误合并为一行（用于界面提示）。 */
		public String errorText() {
			return String.join("；", errors);
		}
	}

	private AiSettingsForm() {
	}

	/**
	 * 校验并解析表单（不含并发度的旧签名：并发度回落默认 3，供旧调用点/测试兼容）。
	 */
	public static Parsed parse(String baseUrlText, String modelText, double temperature,
			String batchText, String timeoutText, String retryText,
			String prevBaseUrl, String prevModel) {
		Parsed base = parse(baseUrlText, modelText, temperature, batchText, timeoutText, retryText,
				Integer.toString(AiSettingsStore.DEFAULT_CONCURRENCY), prevBaseUrl, prevModel);
		return base;
	}

	/**
	 * 校验并解析表单（含「并发请求数」）。空白文本字段回落到上一次保存的值（{@code prevBaseUrl}/{@code prevModel}）。
	 */
	public static Parsed parse(String baseUrlText, String modelText, double temperature,
			String batchText, String timeoutText, String retryText, String concurrencyText,
			String prevBaseUrl, String prevModel) {
		List<String> errors = new ArrayList<>();

		String baseUrl = baseUrlText == null ? "" : baseUrlText.trim();
		if (baseUrl.isEmpty()) {
			baseUrl = prevBaseUrl == null ? "" : prevBaseUrl;
		}
		boolean baseUrlValid = true;
		if (baseUrl.isEmpty()) {
			errors.add("Base URL 不能为空");
			baseUrlValid = false;
		} else if (!(baseUrl.startsWith("http://") || baseUrl.startsWith("https://"))
				|| baseUrl.length() <= "https://".length() || baseUrl.chars().anyMatch(Character::isWhitespace)) {
			errors.add("Base URL 必须以 http:// 或 https:// 开头且不含空白");
			baseUrlValid = false;
		}

		String model = modelText == null ? "" : modelText.trim();
		if (model.isEmpty()) {
			model = prevModel == null ? "" : prevModel;
		}
		boolean modelValid = true;
		if (model.isEmpty()) {
			errors.add("Model ID 不能为空");
			modelValid = false;
		} else if (model.length() > 128 || model.chars().anyMatch(Character::isWhitespace)) {
			errors.add("Model ID 长度不能超过 128 且不能含空白");
			modelValid = false;
		}

		if (Double.isNaN(temperature) || temperature < 0.0 || temperature > 2.0) {
			errors.add("Temperature 必须在 0.00 ~ 2.00 之间");
		}

		int batchSize = parseInt(batchText, "Batch Size", MIN_BATCH_SIZE, MAX_BATCH_SIZE, errors);
		int timeoutSeconds = parseInt(timeoutText, "Timeout(s)", MIN_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS, errors);
		int maxRetries = parseInt(retryText, "Retry Count", MIN_RETRIES, MAX_RETRIES, errors);
		int concurrency = parseInt(concurrencyText, "并发请求数", MIN_CONCURRENCY, MAX_CONCURRENCY, errors);

		double safeTemperature = Double.isNaN(temperature) || temperature < 0.0 || temperature > 2.0 ? 0.3 : temperature;
		if (!baseUrlValid) {
			baseUrl = AiSettingsStore.DEFAULT_BASE_URL;
		}
		if (!modelValid) {
			model = AiSettingsStore.DEFAULT_MODEL;
		}
		return new Parsed(baseUrl, model, safeTemperature,
				batchSize < MIN_BATCH_SIZE ? 50 : batchSize,
				timeoutSeconds < MIN_TIMEOUT_SECONDS ? 60 : timeoutSeconds,
				maxRetries < MIN_RETRIES ? 0 : maxRetries,
				concurrency < MIN_CONCURRENCY ? AiSettingsStore.DEFAULT_CONCURRENCY : concurrency,
				errors);
	}

	private static int parseInt(String text, String label, int min, int max, List<String> errors) {
		String trimmed = text == null ? "" : text.trim();
		if (trimmed.isEmpty()) {
			errors.add(label + " 不能为空");
			return -1;
		}
		long value;
		try {
			value = Long.parseLong(trimmed);
		} catch (NumberFormatException e) {
			errors.add(label + " 必须是整数");
			return -1;
		}
		if (value < min || value > max) {
			errors.add(label + " 必须在 " + min + " ~ " + max + " 之间");
			return -1;
		}
		return (int) value;
	}
}
