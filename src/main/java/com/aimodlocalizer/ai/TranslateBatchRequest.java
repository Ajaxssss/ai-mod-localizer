package com.aimodlocalizer.ai;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 一次批量翻译请求（纯数据，不可变）。
 *
 * @param entries     待翻译的扁平条目 {@code key -> 英文原文}（非 null；元素键值均不得为 null）
 * @param targetLang  目标语言代码，例如 {@code "zh_cn"}；空白时回退为 {@code zh_cn}
 * @param model       模型名（可为空串）
 * @param temperature 采样温度（0.0 ~ 2.0）
 * @param maxTokens   单次响应的最大 token 数
 * @param timeout     单次请求超时（null 时回退为 60 秒）
 */
public record TranslateBatchRequest(
		Map<String, String> entries,
		String targetLang,
		String model,
		double temperature,
		int maxTokens,
		Duration timeout) {

	public TranslateBatchRequest {
		entries = entries == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(entries));
		targetLang = targetLang == null || targetLang.isBlank() ? PromptRules.TARGET_LANG_ZH_CN : targetLang;
		model = model == null ? "" : model;
		if (temperature < 0 || temperature > 2) {
			throw new IllegalArgumentException("temperature 必须在 0.0 ~ 2.0 之间: " + temperature);
		}
		if (maxTokens < 1) {
			throw new IllegalArgumentException("maxTokens 必须 >= 1: " + maxTokens);
		}
		timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
		for (Map.Entry<String, String> e : entries.entrySet()) {
			Objects.requireNonNull(e.getKey(), "entries 中存在 null 键");
			Objects.requireNonNull(e.getValue(), "entries 中存在 null 值: key=" + e.getKey());
		}
	}
}
