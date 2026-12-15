package com.aimodlocalizer.ai;

/**
 * 一次批量翻译的结果（纯数据，不可变）。
 *
 * <p>约定：{@code success == true} 时 {@code content} 为模型返回的原始文本（通常是 {@code {"key":"译文"}}
 * 的 JSON，可能带 markdown 围栏），由 {@link TranslationValidator} 统一解析校验；{@code success == false} 时
 * {@code content} 为 {@code null}、{@code error} 为人类可读失败原因。</p>
 *
 * @param success 是否成功取得模型响应
 * @param content 模型返回的原始内容（成功时非 null）
 * @param error   失败原因（成功时为 null）
 */
public record TranslateBatchResult(boolean success, String content, String error) {

	public static TranslateBatchResult ok(String content) {
		return new TranslateBatchResult(true, content, null);
	}

	public static TranslateBatchResult failure(String error) {
		return new TranslateBatchResult(false, null, error == null || error.isBlank() ? "unknown error" : error);
	}
}
