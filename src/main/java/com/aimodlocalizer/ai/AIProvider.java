package com.aimodlocalizer.ai;

import java.util.concurrent.CompletableFuture;

/**
 * 统一的 AI 翻译提供商接口（Phase 3 核心抽象）。
 *
 * <p>所有实现都必须<b>异步</b>返回 {@link CompletableFuture}，并且绝不在调用线程（尤其不能是 Minecraft
 * 主线程 / 渲染线程）上阻塞做网络 IO。实现内部应使用 JDK {@code java.net.http.HttpClient} 的异步 API，
 * 或把阻塞调用提交到后台线程池。</p>
 *
 * <p>语义约定：</p>
 * <ul>
 *   <li>输入 {@link TranslateBatchRequest#entries()} 是 {@code key -> 英文原文} 的扁平映射；</li>
 *   <li>输出 {@link TranslateBatchResult#content()} 是模型返回的<b>原始内容</b>（通常是含
 *       {@code {"key":"译文"}} 的 JSON 文本，可能带 markdown 围栏），由 {@link TranslationValidator}
 *       统一做解析与校验；</li>
 *   <li>失败（HTTP 非 2xx、网络异常、超时）时返回 {@code success=false} + 人类可读 {@code error}，
 *       <b>不抛异常</b>（除 {@link Error} 外），由 {@link TranslationManager} 决定是否重试。</li>
 * </ul>
 */
public interface AIProvider {

	/**
	 * 异步翻译一批条目。
	 *
	 * @param request 翻译请求（不能为 null）
	 * @return 完成时携带结果的 future；永不以异常形式完成（网络/解析错误都折叠进结果里的 error）
	 */
	CompletableFuture<TranslateBatchResult> translateBatch(TranslateBatchRequest request);

	/**
	 * 提供商的可读名称（默认取实现类名），用于日志与缓存维度区分。
	 */
	default String name() {
		return getClass().getSimpleName();
	}
}
