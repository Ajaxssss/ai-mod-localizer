package com.aimodlocalizer.ai;

import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 翻译编排器：批量翻译、分批、异步执行、队列化、取消、失败重试、超时、限流、进度回调。
 *
 * <h2>设计要点</h2>
 * <ul>
 *   <li><b>绝不在 Minecraft 主线程上做网络 IO</b>：{@link #translate} 立即返回 {@link CompletableFuture}，
 *       实际工作在 JDK {@code Executors} 创建的 <b>daemon 单线程池</b>里串行执行（队列化）；</li>
 *   <li><b>分批</b>：把待译条目按 {@link AIConfig#batchSize()} 切分，逐批调用 {@link AIProvider}；</li>
 *   <li><b>缓存</b>：先查 {@link TranslationCache} 跳过已翻译/手工锁定条目，成功后再写回缓存；</li>
 *   <li><b>重试/校验</b>：每个批次调用 {@link TranslationValidator} 校验，失败按 {@link AIConfig#maxRetries()}
 *       重试，连续失败记错误但绝不覆盖既有官方/人工译文（缓存层有手工锁保护）；</li>
 *   <li><b>超时</b>：请求超时来自 {@link AIConfig#timeoutSeconds()}，另有 get 兜底超时；</li>
 *   <li><b>取消</b>：{@link #cancel()} 置位取消标志并 cancel 在途 HTTP future；</li>
 *   <li><b>限流</b>：批次之间走 {@link Throttler} 最小间隔节流。</li>
 * </ul>
 *
 * <p>安全：本类不打印日志，也不持有 API key 之外的任何明文凭据（API key 只在 {@link AIProvider} 内部使用）。</p>
 */
public final class TranslationManager implements AutoCloseable {

	/** 进度回调（在后台工作线程上调用，非主线程）。 */
	@FunctionalInterface
	public interface ProgressListener {
		void onProgress(int completedKeys, int totalKeys, int failedKeys);
	}

	/** 一次翻译请求。 */
	public record TranslateRequest(String modId, String namespace, String targetLang, Map<String, String> entries) {
		public TranslateRequest {
			entries = entries == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(entries));
		}
	}

	/** 一次翻译结果。 */
	public record TranslateResult(
			Map<String, String> translations,
			int totalKeys,
			int cachedKeys,
			int translatedKeys,
			int failedKeys,
			boolean cancelled,
			List<String> errors) {

		public TranslateResult {
			translations = translations == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(translations));
			errors = errors == null ? List.of() : List.copyOf(errors);
		}

		/** 成功完成的键数（缓存命中 + AI 新译）。 */
		public int completedKeys() {
			return cachedKeys + translatedKeys;
		}
	}

	private final AIProvider provider;
	private final AIConfig config;
	private final TranslationCache cache;
	private final ProgressListener listener;
	private final Throttler throttler;
	private final ExecutorService executor;
	private final Set<CompletableFuture<?>> inFlight = ConcurrentHashMap.newKeySet();
	private final AtomicBoolean cancelled = new AtomicBoolean(false);

	public TranslationManager(AIProvider provider, AIConfig config, TranslationCache cache) {
		this(provider, config, cache, null, Throttler.defaultRate());
	}

	public TranslationManager(AIProvider provider, AIConfig config, TranslationCache cache, ProgressListener listener) {
		this(provider, config, cache, listener, Throttler.defaultRate());
	}

	/** 供测试注入不限流/自定义节流器的构造器（包级可见）。 */
	TranslationManager(AIProvider provider, AIConfig config, TranslationCache cache, ProgressListener listener, Throttler throttler) {
		this.provider = java.util.Objects.requireNonNull(provider, "provider");
		this.config = java.util.Objects.requireNonNull(config, "config");
		this.cache = java.util.Objects.requireNonNull(cache, "cache");
		this.listener = listener;
		this.throttler = java.util.Objects.requireNonNull(throttler, "throttler");
		this.executor = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "aiml-ai-translation");
			t.setDaemon(true);
			return t;
		});
	}

	/**
	 * 异步翻译一组条目（key -> 英文原文），返回（key -> 中文译文）的结果 future。
	 * 立即返回，不阻塞调用线程。
	 */
	public CompletableFuture<TranslateResult> translate(TranslateRequest request) {
		return CompletableFuture.supplyAsync(() -> doTranslate(request), executor);
	}

	/**
	 * 取消当前与后续的翻译操作。已提交但未开始的批次会被跳过；在途 HTTP 请求会被取消。
	 */
	public void cancel() {
		cancelled.set(true);
		for (CompletableFuture<?> future : inFlight) {
			future.cancel(true);
		}
	}

	@Override
	public void close() {
		cancelled.set(true);
		executor.shutdownNow();
	}

	// ------------------------------------------------------------------
	// 内部
	// ------------------------------------------------------------------

	private TranslateResult doTranslate(TranslateRequest request) {
		cancelled.set(false);
		Map<String, String> input = request.entries();
		String targetLang = request.targetLang() == null || request.targetLang().isBlank()
				? PromptRules.TARGET_LANG_ZH_CN : request.targetLang();
		String model = config.model();
		String promptVersion = PromptRules.PROMPT_VERSION;
		String modId = request.modId() == null ? "" : request.modId();
		String namespace = request.namespace() == null ? "" : request.namespace();
		List<String> errors = new ArrayList<>();

		Map<String, String> output = new LinkedHashMap<>();
		int cachedCount = 0;
		List<String> pendingKeys = new ArrayList<>();
		for (Map.Entry<String, String> entry : input.entrySet()) {
			java.util.Optional<String> hit = cache.get(modId, namespace, entry.getKey(), entry.getValue(),
					targetLang, model, promptVersion);
			if (hit.isPresent()) {
				output.put(entry.getKey(), hit.get());
				cachedCount++;
			} else {
				pendingKeys.add(entry.getKey());
			}
		}

		int total = input.size();
		int aiCount = 0;
		int failedCount = 0;

		for (List<String> batchKeys : partition(pendingKeys, config.batchSize())) {
			if (cancelled.get()) {
				break;
			}
			Map<String, String> batch = new LinkedHashMap<>();
			for (String key : batchKeys) {
				batch.put(key, input.get(key));
			}
			Map<String, String> translated = translateBatchWithRetry(batch, request, targetLang, errors);
			for (String key : batchKeys) {
				String value = translated.get(key);
				if (value != null) {
					output.put(key, value);
					cache.put(modId, namespace, key, input.get(key), targetLang, model, promptVersion, value);
					aiCount++;
				} else {
					failedCount++;
				}
			}
			notifyProgress(cachedCount + aiCount, total, failedCount);
		}

		boolean wasCancelled = cancelled.get();
		return new TranslateResult(output, total, cachedCount, aiCount, failedCount, wasCancelled, errors);
	}

	private Map<String, String> translateBatchWithRetry(Map<String, String> batch, TranslateRequest request,
			String targetLang, List<String> errors) {
		int attempts = config.maxRetries() + 1;
		for (int attempt = 0; attempt < attempts; attempt++) {
			if (cancelled.get()) {
				return Map.of();
			}
			try {
				throttler.acquire();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				errors.add("线程被中断");
				return Map.of();
			}

			CompletableFuture<TranslateBatchResult> future;
			try {
				future = provider.translateBatch(new TranslateBatchRequest(batch, targetLang, config.model(),
						config.temperature(), config.maxTokens(), Duration.ofSeconds(config.timeoutSeconds())));
			} catch (RuntimeException e) {
				errors.add("provider 调用失败: " + describe(e));
				return Map.of();
			}
			inFlight.add(future);
			if (cancelled.get()) {
				future.cancel(true);
				inFlight.remove(future);
				return Map.of();
			}
			try {
				TranslateBatchResult result = future.get(config.timeoutSeconds() + 2L, TimeUnit.SECONDS);
				if (result.success()) {
					TranslationValidator.ValidationResult v = TranslationValidator.validate(batch, result.content());
					if (v.valid()) {
						return v.translations();
					}
					if (attempt == attempts - 1) {
						errors.add("校验失败（重试 " + attempt + " 次后）: " + String.join("; ", v.issues()));
						return Map.of();
					}
				} else if (attempt == attempts - 1) {
					// 超时与普通失败（网络错误/非 2xx/解析失败）区分记录，超时单独分类
					if (result.timedOut()) {
						errors.add("超时（>" + config.timeoutSeconds() + "s）");
					} else {
						errors.add("翻译失败: " + result.error());
					}
					return Map.of();
				}
			} catch (TimeoutException e) {
				// 防御性兜底：provider 正常时其自身超时已折叠进 result.timedOut()，此处仅在 provider future 永不完成时触发
				future.cancel(true);
				if (attempt == attempts - 1) {
					errors.add("超时（>" + config.timeoutSeconds() + "s）");
					return Map.of();
				}
			} catch (CancellationException e) {
				cancelled.set(true);
				return Map.of();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				errors.add("线程被中断");
				return Map.of();
			} catch (ExecutionException e) {
				if (attempt == attempts - 1) {
					Throwable cause = e.getCause();
					boolean isTimeout = cause instanceof HttpTimeoutException;
					errors.add(isTimeout ? "超时（>" + config.timeoutSeconds() + "s）" : "请求异常: " + describe(cause));
					return Map.of();
				}
			} finally {
				inFlight.remove(future);
			}

			// 重试前简单退避，避免紧贴失败
			sleepQuietly(attempt * 200L);
		}
		return Map.of();
	}

	private void notifyProgress(int completed, int total, int failed) {
		if (listener != null) {
			try {
				listener.onProgress(completed, total, failed);
			} catch (RuntimeException ignored) {
				// 回调异常不影响主流程
			}
		}
	}

	private static List<List<String>> partition(List<String> keys, int batchSize) {
		List<List<String>> batches = new ArrayList<>();
		for (int i = 0; i < keys.size(); i += batchSize) {
			batches.add(keys.subList(i, Math.min(keys.size(), i + batchSize)));
		}
		return batches;
	}

	private static void sleepQuietly(long millis) {
		if (millis <= 0) {
			return;
		}
		try {
			Thread.sleep(millis);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		return text.length() > 300 ? text.substring(0, 300) + "…" : text;
	}
}
