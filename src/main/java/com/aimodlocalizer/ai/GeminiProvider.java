package com.aimodlocalizer.ai;

import java.util.concurrent.CompletableFuture;

/**
 * Google Gemini generateContent 协议的占位实现（Phase 3 仅结构占位）。
 *
 * <p>后续扩展点（后续阶段接入，Phase 3 不实现）：</p>
 * <ul>
 *   <li>端点：{@code POST {baseUrl}/v1beta/models/{model}:generateContent}；</li>
 *   <li>鉴权：{@code x-goog-api-key} 头或 query 参数 {@code key}；</li>
 *   <li>请求体：{@code contents[0].parts[0].text}；</li>
 *   <li>响应解析：取 {@code candidates[0].content.parts[0].text}。</li>
 * </ul>
 */
public final class GeminiProvider implements AIProvider {

	@Override
	public CompletableFuture<TranslateBatchResult> translateBatch(TranslateBatchRequest request) {
		throw new UnsupportedOperationException("GeminiProvider 尚未实现（Phase 3 仅占位）；协议见类注释");
	}
}
