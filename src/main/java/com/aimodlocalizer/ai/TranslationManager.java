package com.aimodlocalizer.ai;

import com.aimodlocalizer.AiModLocalizer;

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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 翻译编排器：批量翻译、分批、异步执行、队列化、取消、失败重试、超时、限流、进度回调。
 *
 * <h2>设计要点</h2>
 * <ul>
 *   <li><b>绝不在 Minecraft 主线程上做网络 IO</b>：{@link #translate} 立即返回 {@link CompletableFuture}，
 *       实际工作在 JDK {@code Executors} 创建的 <b>daemon 单线程池</b>里串行执行（队列化）；</li>
 *   <li><b>分批 + 批次并发</b>：把待译条目按 {@link AIConfig#batchSize()} 切分，按 {@link AIConfig#concurrency()}
 *       （默认 3，1..8）在同一命名空间内<b>并发</b>调用 {@link AIProvider}（{@code concurrency=1} 时退化为严格串行）；
 *       并发下 {@code BatchProgress} 仍为每批完成发一次，{@code batchIndex} 为已完成批次数（1..batchCount，单调）；</li>
 *   <li><b>缓存</b>：先查 {@link TranslationCache} 跳过已翻译/手工锁定条目，成功后再写回缓存；</li>
 *   <li><b>重试/校验</b>：每个批次调用 {@link TranslationValidator} 校验，失败按 {@link AIConfig#maxRetries()}
 *       重试，连续失败记错误但绝不覆盖既有官方/人工译文（缓存层有手工锁保护）；</li>
 *   <li><b>超时</b>：请求超时来自 {@link AIConfig#timeoutSeconds()}（provider 侧覆盖到响应体读取结束 + 本类 get 兜底超时）；
 *       超时后若该批条目数 &gt; 1 且还有重试预算，则把批次<b>对半拆分</b>后重试（避免把同一份大 batch 原样重发给模型）；</li>
 *   <li><b>观测</b>：每次请求开始/完成/超时/失败/拆批输出一行 INFO 日志（只含 modId/namespace/批次数/条数/耗时，绝不含 key 或响应体），
 *       并通过 {@link ActivityListener} 通知 GUI「正在等待模型响应」的计时起点；</li>
 *   <li><b>取消</b>：{@link #cancel()} 置位取消标志并 cancel 在途 HTTP future（会连带中止底层 HTTP 交换，立即返回）；</li>
 *   <li><b>限流</b>：批次之间走 {@link Throttler} 最小间隔节流。</li>
 * </ul>
 *
 * <p>安全：本类不打印 apiKey，也不打印请求/响应体内容（日志只有计数、耗时与简短错误摘要）。</p>
 */
public final class TranslationManager implements AutoCloseable {

	/** 进度回调（在后台工作线程上调用，非主线程）。 */
	@FunctionalInterface
	public interface ProgressListener {
		void onProgress(int completedKeys, int totalKeys, int failedKeys);
	}

	/** 每批完成后的富进度回调（在后台工作线程上调用，非主线程）。 */
	@FunctionalInterface
	public interface BatchProgressListener {
		void onBatch(BatchProgress progress);
	}

	/**
	 * 单批进度（供 {@link BatchProgressListener} 使用）。
	 *
	 * <p>Phase 5：额外携带该批本次成功得到的译文 {@code translations}（key → 中文）与所属 {@code namespace}，
	 * 供队列协调器「每批落盘」——翻译中途取消/崩溃/断电时，已完成批次已写入 {@code zh_cn.ai.json}，重启只补剩余键。</p>
	 */
	public record BatchProgress(String modId, String namespace, int batchIndex, int batchCount,
			int completedKeys, int totalKeys, int failedKeys, Map<String, String> translations) {
		public BatchProgress {
			modId = modId == null ? "" : modId;
			namespace = namespace == null ? "" : namespace;
			translations = translations == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(translations));
		}
	}

	/**
	 * 请求级活动（后台线程）：{@code phase} ∈ request（开始等待模型响应）/ done / timeout / failed / retry / split / cancelled。
	 * 供 {@link TranslationCoordinator} 与 GUI 显示「正在等待 Ns（单次超时 60s）」，也便于日志定位。
	 */
	public record Activity(String modId, String namespace, int batchIndex, int batchCount, int keys,
			int attempt, int maxAttempts, int timeoutSeconds, String phase) {
		public Activity {
			modId = modId == null ? "" : modId;
			namespace = namespace == null ? "" : namespace;
			phase = phase == null ? "" : phase;
		}
	}

	/** 请求级活动回调（后台线程调用）。 */
	@FunctionalInterface
	public interface ActivityListener {
		void onActivity(Activity activity);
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
	private final AtomicBoolean paused = new AtomicBoolean(false);
	private final AtomicBoolean running = new AtomicBoolean(false);
	private final Object pauseLock = new Object();
	private volatile BatchProgressListener batchListener;
	private volatile ActivityListener activityListener;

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
	 * 立即返回，不阻塞调用线程。等价于 {@link #translate(TranslateRequest, boolean)} 的 {@code force=false}。
	 */
	public CompletableFuture<TranslateResult> translate(TranslateRequest request) {
		return translate(request, false);
	}

	/**
	 * 异步翻译一组条目。
	 *
	 * @param force 强制重译：{@code true} 时对已有缓存译文但<b>非手工锁定</b>（{@code manualLocked}）的键重新翻译；
	 *              手工锁定键始终保护不覆盖。{@code false} 时正常走缓存（已译跳过）。
	 */
	public CompletableFuture<TranslateResult> translate(TranslateRequest request, boolean force) {
		return CompletableFuture.supplyAsync(() -> doTranslate(request, force), executor);
	}

	/**
	 * 取消当前与后续的翻译操作。已提交但未开始的批次会被跳过；在途 HTTP 请求会被取消。
	 * 与暂停并存：cancel 优先，会解除暂停并终止。
	 */
	public void cancel() {
		cancelled.set(true);
		resumeIfPaused();
		for (CompletableFuture<?> future : inFlight) {
			future.cancel(true);
		}
	}

	/** 暂停：当前批次结束后挂起（不取消、可继续），直到 {@link #resume()}。 */
	public void pause() {
		paused.set(true);
	}

	/** 继续被暂停的任务。 */
	public void resume() {
		paused.set(false);
		resumeIfPaused();
	}

	/** 是否处于暂停状态。 */
	public boolean isPaused() {
		return paused.get();
	}

	/** 是否已被取消（cancel 后保持 true，直到调用方显式 {@link #reset()} 开始新一轮任务）。 */
	public boolean isCancelled() {
		return cancelled.get();
	}

	/**
	 * 开始新一轮任务前显式复位取消/暂停标志。
	 *
	 * <p><b>注意</b>：{@link #translate} 不再隐式清空取消标志——否则「取消后队列里下一个请求才开始执行」会把取消重置掉继续发请求。
	 * 取消对已提交（含排队中）的所有请求持续生效，只有调用方显式 reset 才能重新开始。</p>
	 */
	public void reset() {
		cancelled.set(false);
		paused.set(false);
		resumeIfPaused();
	}

	/** 是否有任务正在执行（含暂停挂起期间）。 */
	public boolean isRunning() {
		return running.get();
	}

	/** 设置富进度回调（每批完成时调用）。 */
	public void setBatchProgressListener(BatchProgressListener batchListener) {
		this.batchListener = batchListener;
	}

	/** 设置请求级活动回调（每次请求开始/结束/超时/拆批时调用）。 */
	public void setActivityListener(ActivityListener activityListener) {
		this.activityListener = activityListener;
	}

	private void notifyActivity(Activity activity) {
		ActivityListener l = activityListener;
		if (l != null) {
			try {
				l.onActivity(activity);
			} catch (RuntimeException ignored) {
				// 回调异常不影响主流程
			}
		}
	}

	@Override
	public void close() {
		cancelled.set(true);
		resumeIfPaused();
		executor.shutdownNow();
	}

	private void resumeIfPaused() {
		synchronized (pauseLock) {
			pauseLock.notifyAll();
		}
	}

	/** 挂起等待，直到暂停解除或被取消（cancel 优先）。 */
	private void awaitIfPaused() {
		synchronized (pauseLock) {
			while (paused.get() && !cancelled.get()) {
				try {
					pauseLock.wait(200L);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				}
			}
		}
	}

	// ------------------------------------------------------------------
	// 内部
	// ------------------------------------------------------------------

	private TranslateResult doTranslate(TranslateRequest request, boolean force) {
		// 不在此处清空 cancelled：cancel() 必须对队列中尚未开始的请求持续生效（直到调用方 reset() 开新任务）
		running.set(true);
		try {
			return doTranslateInternal(request, force);
		} finally {
			running.set(false);
		}
	}

	private TranslateResult doTranslateInternal(TranslateRequest request, boolean force) {
		Map<String, String> input = request.entries();
		if (cancelled.get()) {
			// 已取消：排队中的请求直接返回取消结果，不读缓存、不发网络请求
			return new TranslateResult(Map.of(), input.size(), 0, 0, 0, true, List.of());
		}
		String targetLang = request.targetLang() == null || request.targetLang().isBlank()
				? PromptRules.TARGET_LANG_ZH_CN : request.targetLang();
		String model = config.model();
		String promptVersion = PromptRules.PROMPT_VERSION;
		String modId = request.modId() == null ? "" : request.modId();
		String namespace = request.namespace() == null ? "" : request.namespace();
		// 并发路径下多批会同时写错误列表 / 结果表 → 线程安全容器
		List<String> errors = Collections.synchronizedList(new ArrayList<>());

		Map<String, String> outputMap = new ConcurrentHashMap<>();
		int cachedCount = 0;
		List<String> pendingKeys = new ArrayList<>();
		for (Map.Entry<String, String> entry : input.entrySet()) {
			String key = entry.getKey();
			String value = entry.getValue();
			boolean manual = cache.isManualLocked(modId, namespace, key, targetLang, model, promptVersion);
			if (!force || manual) {
				java.util.Optional<String> hit = cache.get(modId, namespace, key, value, targetLang, model, promptVersion);
				if (hit.isPresent()) {
					outputMap.put(key, hit.get());
					cachedCount++;
					continue;
				}
			}
			// force=true 且非手工锁：跳过缓存命中，强制重译
			pendingKeys.add(key);
		}

		final int total = input.size();
		final int cached = cachedCount;
		final AtomicInteger aiCount = new AtomicInteger();
		final AtomicInteger failedCount = new AtomicInteger();

		List<List<String>> batches = partition(pendingKeys, config.batchSize());
		final int batchCount = batches.size();
		final int concurrency = Math.max(AIConfig.MIN_CONCURRENCY, Math.min(AIConfig.MAX_CONCURRENCY, config.concurrency()));

		if (concurrency <= 1 || batchCount <= 1) {
			// 串行路径（并发度=1 或只有 1 批）：与旧行为完全一致
			int batchIndex = 0;
			for (List<String> batchKeys : batches) {
				if (cancelled.get()) {
					break;
				}
				awaitIfPaused();
				if (cancelled.get()) {
					break;
				}
				batchIndex++;
				Map<String, String> batch = new LinkedHashMap<>();
				for (String key : batchKeys) {
					batch.put(key, input.get(key));
				}
				Map<String, String> translated = translateBatchWithRetry(batch, request, targetLang, errors,
						new BatchContext(modId, namespace, batchIndex, batchCount));
				Map<String, String> batchTranslations = new LinkedHashMap<>();
				for (String key : batchKeys) {
					String value = translated.get(key);
					if (value != null) {
						outputMap.put(key, value);
						batchTranslations.put(key, value);
						cache.put(modId, namespace, key, input.get(key), targetLang, model, promptVersion, value);
						aiCount.incrementAndGet();
					} else {
						failedCount.incrementAndGet();
					}
				}
				notifyProgress(cached + aiCount.get(), total, failedCount.get());
				notifyBatch(new BatchProgress(modId, namespace, batchIndex, batchCount, cached + aiCount.get(), total,
						failedCount.get(), batchTranslations));
			}
		} else {
			// 并发路径：同一 namespace 内多批同时在途（上限 = concurrency），显著缩短多批翻译的总等待时间。
			// 语义：提交每一批之前 awaitIfPaused()（暂停只在批间生效，不打断在途批次）；cancel 后不再提交新批并在途请求被 cancel。
			int workers = Math.min(concurrency, batchCount);
			ExecutorService pool = Executors.newFixedThreadPool(workers, r -> {
				Thread t = new Thread(r, "aiml-ai-batch");
				t.setDaemon(true);
				return t;
			});
			java.util.concurrent.Semaphore permits = new java.util.concurrent.Semaphore(concurrency);
			final AtomicInteger completedBatches = new AtomicInteger();
			List<CompletableFuture<Void>> tasks = new ArrayList<>();
			try {
				for (List<String> batchKeys : batches) {
					if (cancelled.get()) {
						break;
					}
					awaitIfPaused();
					if (cancelled.get()) {
						break;
					}
					try {
						permits.acquire(); // 背压：最多 concurrency 个批次同时在途
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
						break;
					}
					if (cancelled.get()) {
						permits.release();
						break;
					}
					Map<String, String> batch = new LinkedHashMap<>();
					for (String key : batchKeys) {
						batch.put(key, input.get(key));
					}
					final List<String> keysCopy = List.copyOf(batchKeys);
					final int batchNo = tasks.size() + 1;
					tasks.add(CompletableFuture.runAsync(() -> {
						try {
							Map<String, String> translated = translateBatchWithRetry(batch, request, targetLang, errors,
									new BatchContext(modId, namespace, batchNo, batchCount));
							Map<String, String> batchTranslations = new LinkedHashMap<>();
							for (String key : keysCopy) {
								String value = translated.get(key);
								if (value != null) {
									outputMap.put(key, value);
									batchTranslations.put(key, value);
									cache.put(modId, namespace, key, input.get(key), targetLang, model, promptVersion, value);
									aiCount.incrementAndGet();
								} else {
									failedCount.incrementAndGet();
								}
							}
							int done = completedBatches.incrementAndGet();
							int completedNow = cached + aiCount.get();
							int failedNow = failedCount.get();
							notifyProgress(completedNow, total, failedNow);
							notifyBatch(new BatchProgress(modId, namespace, done, batchCount, completedNow, total,
									failedNow, batchTranslations));
						} catch (RuntimeException e) {
							// 单个批次任务内部未预期异常不能拖垮其它在途批次
							errors.add("批次执行异常: " + describe(e));
							int done = completedBatches.incrementAndGet();
							notifyBatch(new BatchProgress(modId, namespace, done, batchCount, cached + aiCount.get(), total,
									failedCount.get(), Map.of()));
						} finally {
							permits.release();
						}
					}, pool));
				}
				if (!tasks.isEmpty()) {
					CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();
				}
			} finally {
				pool.shutdown();
			}
		}

		// 按输入顺序组装结果（并发下 outputMap 无序）
		Map<String, String> output = new LinkedHashMap<>();
		for (String key : input.keySet()) {
			String value = outputMap.get(key);
			if (value != null) {
				output.put(key, value);
			}
		}
		boolean wasCancelled = cancelled.get();
		return new TranslateResult(output, total, cached, aiCount.get(), failedCount.get(), wasCancelled,
				new ArrayList<>(errors));
	}

	private void notifyBatch(BatchProgress progress) {
		BatchProgressListener l = batchListener;
		if (l != null) {
			try {
				l.onBatch(progress);
			} catch (RuntimeException ignored) {
				// 回调异常不影响主流程
			}
		}
	}

	/** 批次上下文（日志/活动回调用）：所属 modId / namespace / 第几批 / 共几批。 */
	private record BatchContext(String modId, String namespace, int batchIndex, int batchCount) {
	}

	private static long elapsedMs(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000L;
	}

	private static void info(String fmt, Object... args) {
		try {
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] " + fmt, args);
		} catch (Throwable ignored) {
			// 日志失败不影响翻译
		}
	}

	/**
	 * 翻译一个批次（含校验重试）。
	 *
	 * <p>重试策略：
	 * <ul>
	 *   <li>普通失败 / 校验失败 / 超时：按 {@link AIConfig#maxRetries()} 重试；</li>
	 *   <li><b>超时且 batch.size() &gt; 1 且还有重试预算</b>：把该批<b>对半拆成两个子批</b>递归翻译（每个子批各自有完整的重试预算），
	 *       不再把同一份大 batch 原样重发给模型——大 batch 在慢模型上更容易再次超时，且会重复计费；</li>
	 *   <li>{@code batch.size() == 1} 的超时继续按原逻辑重试同一单条，全部失败后记入 errors。</li>
	 * </ul>
	 * 每次请求开始/完成/超时/失败/拆批都输出一行 INFO 日志（只有 mod/ns/批号/条数/耗时，不含 key 或响应体）。
	 */
	private Map<String, String> translateBatchWithRetry(Map<String, String> batch, TranslateRequest request,
			String targetLang, List<String> errors, BatchContext ctx) {
		int attempts = config.maxRetries() + 1;
		int timeoutSeconds = config.timeoutSeconds();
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

			final int attemptNo = attempt + 1;
			final long startNanos = System.nanoTime();
			info("translate request | mod={} ns={} batch={}/{} keys={} attempt={}/{} timeout={}s",
					ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(), attemptNo, attempts, timeoutSeconds);
			notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
					attemptNo, attempts, timeoutSeconds, "request"));

			CompletableFuture<TranslateBatchResult> future;
			try {
				future = provider.translateBatch(new TranslateBatchRequest(batch, targetLang, config.model(),
						config.temperature(), config.maxTokens(), Duration.ofSeconds(timeoutSeconds)));
			} catch (RuntimeException e) {
				errors.add("provider 调用失败: " + describe(e));
				info("translate failed | mod={} ns={} batch={}/{} keys={} attempt={}/{} error=provider-call-threw: {}",
						ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(), attemptNo, attempts, describe(e));
				notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
						attemptNo, attempts, timeoutSeconds, "failed"));
				return Map.of();
			}
			inFlight.add(future);
			if (cancelled.get()) {
				future.cancel(true);
				inFlight.remove(future);
				notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
						attemptNo, attempts, timeoutSeconds, "cancelled"));
				return Map.of();
			}
			boolean timedOut = false;
			try {
				TranslateBatchResult result = future.get(timeoutSeconds + 2L, TimeUnit.SECONDS);
				if (result.success()) {
					TranslationValidator.ValidationResult v = TranslationValidator.validate(batch, result.content());
					if (v.valid()) {
						info("translate done | mod={} ns={} batch={}/{} keys={} attempt={}/{} took={}ms",
								ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(), attemptNo, attempts, elapsedMs(startNanos));
						notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
								attemptNo, attempts, timeoutSeconds, "done"));
						return v.translations();
					}
					if (attempt == attempts - 1) {
						errors.add("校验失败（重试 " + attempt + " 次后）: " + String.join("; ", v.issues()));
						info("translate failed | mod={} ns={} batch={}/{} keys={} attempt={}/{} took={}ms error=validation: {}",
								ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(), attemptNo, attempts, elapsedMs(startNanos), String.join("; ", v.issues()));
						notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
								attemptNo, attempts, timeoutSeconds, "failed"));
						return Map.of();
					}
					info("translate retry | mod={} ns={} batch={}/{} keys={} attempt={}/{} reason=validation took={}ms",
							ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(), attemptNo, attempts, elapsedMs(startNanos));
				} else {
					if (result.timedOut()) {
						timedOut = true;
					}
					if (attempt == attempts - 1) {
						// 超时与普通失败（网络错误/非 2xx/解析失败）区分记录，超时单独分类
						if (timedOut) {
							errors.add("超时（>" + timeoutSeconds + "s）");
						} else {
							errors.add("翻译失败: " + result.error());
						}
						info("translate {} | mod={} ns={} batch={}/{} keys={} attempt={}/{} took={}ms error={}",
								timedOut ? "timeout" : "failed", ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(),
								batch.size(), attemptNo, attempts, elapsedMs(startNanos), result.error());
						notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
								attemptNo, attempts, timeoutSeconds, timedOut ? "timeout" : "failed"));
						return Map.of();
					}
					info("translate {} | mod={} ns={} batch={}/{} keys={} attempt={}/{} took={}ms -> will retry, error={}",
							timedOut ? "timeout" : "failed", ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(),
							batch.size(), attemptNo, attempts, elapsedMs(startNanos), result.error());
				}
			} catch (TimeoutException e) {
				// 防御性兜底：provider 正常时其自身整体超时已折叠进 result.timedOut()，此处仅在 provider future 永不完成时触发
				future.cancel(true);
				timedOut = true;
				info("translate timeout | mod={} ns={} batch={}/{} keys={} attempt={}/{} took={}ms (get fallback >{}s)",
						ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(), attemptNo, attempts,
						elapsedMs(startNanos), timeoutSeconds + 2L);
				if (attempt == attempts - 1) {
					errors.add("超时（>" + timeoutSeconds + "s）");
					notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
							attemptNo, attempts, timeoutSeconds, "timeout"));
					return Map.of();
				}
			} catch (CancellationException e) {
				cancelled.set(true);
				notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
						attemptNo, attempts, timeoutSeconds, "cancelled"));
				return Map.of();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				errors.add("线程被中断");
				return Map.of();
			} catch (ExecutionException e) {
				if (attempt == attempts - 1) {
					Throwable cause = e.getCause();
					boolean isTimeout = cause instanceof HttpTimeoutException;
					errors.add(isTimeout ? "超时（>" + timeoutSeconds + "s）" : "请求异常: " + describe(cause));
					info("translate {} | mod={} ns={} batch={}/{} keys={} attempt={}/{} took={}ms error={}",
							isTimeout ? "timeout" : "failed", ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(),
							batch.size(), attemptNo, attempts, elapsedMs(startNanos), describe(cause));
					notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
							attemptNo, attempts, timeoutSeconds, isTimeout ? "timeout" : "failed"));
					return Map.of();
				}
			} finally {
				inFlight.remove(future);
			}

			if (timedOut && batch.size() > 1) {
				// 超时拆半重试：不再把同一份大 batch 原样重发（慢模型 + 大 batch 易连续超时并重复计费）
				return retrySplitInHalf(batch, request, targetLang, errors, ctx);
			}
			// 重试前简单退避，避免紧贴失败
			sleepQuietly((attempt + 1) * 200L);
		}
		return Map.of();
	}

	/** 把超时的大批次按条目顺序对半拆成两个子批，各自递归翻译（子批有各自的重试/再拆分预算），结果合并返回。 */
	private Map<String, String> retrySplitInHalf(Map<String, String> batch, TranslateRequest request,
			String targetLang, List<String> errors, BatchContext ctx) {
		List<String> keys = new ArrayList<>(batch.keySet());
		int mid = keys.size() / 2;
		Map<String, String> left = new LinkedHashMap<>();
		Map<String, String> right = new LinkedHashMap<>();
		for (int i = 0; i < keys.size(); i++) {
			String key = keys.get(i);
			if (i < mid) {
				left.put(key, batch.get(key));
			} else {
				right.put(key, batch.get(key));
			}
		}
		info("translate split | mod={} ns={} batch={}/{} timeout on {} keys -> retry as {} + {}",
				ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(), left.size(), right.size());
		notifyActivity(new Activity(ctx.modId(), ctx.namespace(), ctx.batchIndex(), ctx.batchCount(), batch.size(),
				0, 0, config.timeoutSeconds(), "split"));
		Map<String, String> merged = new LinkedHashMap<>();
		merged.putAll(translateBatchWithRetry(left, request, targetLang, errors, ctx));
		if (cancelled.get()) {
			return merged;
		}
		merged.putAll(translateBatchWithRetry(right, request, targetLang, errors, ctx));
		return merged;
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
