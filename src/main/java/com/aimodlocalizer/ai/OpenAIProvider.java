package com.aimodlocalizer.ai;

import java.util.concurrent.CompletableFuture;

/**
 * OpenAI 官方端点的占位实现。
 *
 * <p>OpenAI 官方 Chat Completions 协议已由 {@link OpenAICompatibleProvider} 完整实现，本类仅作为
 * {@link AIProviderType#OPENAI} 的分发占位保留，供后续“按类型注册 provider”的工厂使用；直接调用会抛出
 * 明确的“未实现”异常。</p>
 */
public final class OpenAIProvider implements AIProvider {

	@Override
	public CompletableFuture<TranslateBatchResult> translateBatch(TranslateBatchRequest request) {
		throw new UnsupportedOperationException("OpenAIProvider 是占位实现，请使用 OpenAICompatibleProvider（同一套 Chat Completions 协议）");
	}
}
