package com.aimodlocalizer.ai;

import java.util.concurrent.CompletableFuture;

/**
 * Anthropic Messages 协议的占位实现（Phase 3 仅结构占位）。
 *
 * <p>后续扩展点（后续阶段接入，Phase 3 不实现）：</p>
 * <ul>
 *   <li>端点：{@code POST {baseUrl}/v1/messages}；</li>
 *   <li>鉴权头：{@code x-api-key} + {@code anthropic-version}；</li>
 *   <li>请求体：{@code model}、{@code max_tokens}、{@code temperature}、{@code system}、{@code messages}
 *       （role 只允许 {@code user}/{@code assistant}，无 {@code system} 角色）；</li>
 *   <li>响应解析：取 {@code content[0].text}。</li>
 * </ul>
 */
public final class AnthropicProvider implements AIProvider {

	@Override
	public CompletableFuture<TranslateBatchResult> translateBatch(TranslateBatchRequest request) {
		throw new UnsupportedOperationException("AnthropicProvider 尚未实现（Phase 3 仅占位）；协议见类注释");
	}
}
