package com.aimodlocalizer.ai;

/**
 * AI 翻译引擎支持的提供商类型。
 *
 * <ul>
 *   <li>{@link #OPENAI}：OpenAI 官方 Chat Completions 协议（已有完整实现 {@link OpenAICompatibleProvider}）；</li>
 *   <li>{@link #ANTHROPIC}：Anthropic Messages 协议（Phase 3 仅占位，见 {@link AnthropicProvider}）；</li>
 *   <li>{@link #GEMINI}：Google Gemini generateContent 协议（Phase 3 仅占位，见 {@link GeminiProvider}）。</li>
 * </ul>
 *
 * <p>注意：该枚举只做“类型标记”，不绑定任何具体端点实现；具体走哪个类由 {@code AIConfig#provider()} 决定，
 * 上层根据该值从注册表/工厂里挑选 {@link AIProvider} 实现。</p>
 */
public enum AIProviderType {
	OPENAI,
	ANTHROPIC,
	GEMINI
}
