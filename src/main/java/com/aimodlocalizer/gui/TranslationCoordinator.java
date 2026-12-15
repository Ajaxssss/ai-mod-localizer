package com.aimodlocalizer.gui;

import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.ai.TranslationCache;
import com.aimodlocalizer.ai.TranslationManager;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 翻译任务队列协调器（纯 Java，不依赖 Minecraft，可单测）。
 *
 * <h2>解决的问题</h2>
 * <ul>
 *   <li><b>按 namespace 逐个翻译</b>：一个 Mod 可能有多个 {@code assets/<namespace>}（且 namespace 不一定等于 modId），
 *       {@link #planNamespaces} 按 {@link NamespaceInfo#namespace()} 生成请求，返回的译文由 {@link OutputSink} 合并写入
 *       {@code <namespace>/zh_cn.ai.json}，<b>不再丢弃</b> {@code TranslateResult.translations()}；</li>
 *   <li><b>多 Mod 顺序队列</b>：{@link #start} 接收多个 Mod，按顺序逐个执行；同一时刻只有一个任务在跑，{@link GuiState}
 *       显示的是「当前 Mod 聚合后的总条目 / 已完成 / 失败」——单 Mod 多 namespace 时 total = Σ 各 namespace 条目数，
 *       completed/failed 跨 namespace 累加，不再出现每个 Mod 各自 startTask 互相覆盖、whenComplete 互相回写的问题；</li>
 *   <li><b>取消真正生效</b>：{@link #cancel()} 置位 {@code cancelRequested} 并转调 {@link Translator#cancel()}；当前 namespace
 *       返回 cancelled 后立即停止后续 namespace 与后续 Mod（不再提交），也不会被队列中下一个请求把取消标志清掉
 *       （{@code TranslationManager} 已改为只有显式 {@code reset()} 才会清 cancelled）；</li>
 *   <li><b>失败/取消仍写成功部分</b>：每个 namespace 完成后无论 failed/cancelled，都把 {@code translations()} 中已有的成功译文落盘；</li>
 *   <li><b>同一时间只允许一个队列</b>：{@link #start} 在已有任务运行时返回 {@code null}（调用方提示用户先等待/取消）；</li>
 *   <li>队列线程为独立 daemon 单线程 {@code aiml-translation-queue}，绝不在渲染线程阻塞等待网络。</li>
 * </ul>
 */
public final class TranslationCoordinator {

	/** 一个待翻译的 namespace 任务（namespace 必须是实际 {@code assets/<namespace>} 目录名，不能拿 modId 代替）。 */
	public record NamespaceJob(String namespace, Map<String, String> entries) {
		public NamespaceJob {
			entries = entries == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(entries));
		}
	}

	/** 底层翻译器抽象（生产由 {@link TranslationManager} 适配；测试可注入假实现）。 */
	public interface Translator {
		/** 开始新队列前复位取消/暂停状态。 */
		void reset();

		/** 异步翻译一个 namespace；返回该 namespace 的译文结果。 */
		CompletableFuture<TranslationManager.TranslateResult> translate(String modId, String namespace,
				Map<String, String> entries, boolean force);

		/** 安装批次进度监听（每批完成回调，后台线程）。 */
		void setBatchListener(Consumer<TranslationManager.BatchProgress> listener);

		void cancel();

		void pause();

		void resume();

		/**
		 * 请求级活动回调（开始等待模型响应 / 完成 / 超时 / 失败 / 拆批 / 取消）。
		 * 默认 no-op，兼容既有假实现；生产由 AimlGuiClient 的适配器转给 TranslationManager.setActivityListener。
		 */
		default void setActivityListener(Consumer<TranslationManager.Activity> listener) {
		}
	}

	/** 译文落盘抽象：把某 namespace 的译文合并写盘并返回合并后总键数（测试可注入临时目录上的 {@link AiTranslationStore} 适配）。 */
	@FunctionalInterface
	public interface OutputSink {
		int merge(String namespace, Map<String, String> translations) throws Exception;

		/**
		 * Phase 5d（Y3）：带「本次写入的键 → 生成译文的英文 sourceHash」的合并写盘重载；生产实现覆写它以同步
		 * {@code zh_cn.ai.meta.json} 元数据 sidecar（默认退回两参版本，兼容测试/旧实现）。
		 */
		default int merge(String namespace, Map<String, String> translations, Map<String, String> keySourceHashes) throws Exception {
			return merge(namespace, translations);
		}
	}

	/** 任务规划抽象：默认按 jar 口径增量规划；Phase 5 生产接线使用「有效翻译 + 基线 modified 键」的 {@link IncrementalPlanner}。 */
	@FunctionalInterface
	public interface JobPlanner {
		List<NamespaceJob> plan(ModInfo mod, boolean force);
	}

	/** 单个 Mod 队列执行结束回调（ok=true 表示该 Mod 所有 namespace 无失败、未被取消，可安全 markDone 基线）。 */
	@FunctionalInterface
	public interface ModRunListener {
		void onModFinished(ModInfo mod, boolean ok);
	}

	private final GuiState state;
	private final Translator translator;
	private final OutputSink sink;
	private final Runnable onOutputPublished;
	private final JobPlanner planner;
	private final java.util.concurrent.ExecutorService queueExecutor;
	private final AtomicBoolean active = new AtomicBoolean(false);

	private volatile boolean cancelRequested = false;
	private volatile boolean pauseRequested = false;
	private volatile CompletableFuture<Void> currentRun = CompletableFuture.completedFuture(null);
	private volatile ModRunListener modRunListener;

	public TranslationCoordinator(GuiState state, Translator translator, OutputSink sink, Runnable onOutputPublished) {
		this(state, translator, sink, onOutputPublished, TranslationCoordinator::planNamespaces);
	}

	public TranslationCoordinator(GuiState state, Translator translator, OutputSink sink, Runnable onOutputPublished,
			JobPlanner planner) {
		this.state = java.util.Objects.requireNonNull(state, "state");
		this.translator = java.util.Objects.requireNonNull(translator, "translator");
		this.sink = java.util.Objects.requireNonNull(sink, "sink");
		this.onOutputPublished = onOutputPublished == null ? () -> { } : onOutputPublished;
		this.planner = planner == null ? TranslationCoordinator::planNamespaces : planner;
		this.queueExecutor = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "aiml-translation-queue");
			t.setDaemon(true);
			return t;
		});
	}

	/** 设置单个 Mod 完成回调（队列线程上调用；ok=true 仅当该 Mod 无失败/取消/写盘错误）。 */
	public void setModRunListener(ModRunListener listener) {
		this.modRunListener = listener;
	}

	// ------------------------------------------------------------------
	// 规划：Mod -> 各 namespace 待译条目
	// ------------------------------------------------------------------

	/**
	 * 按 {@code mod.namespaces()} 生成翻译任务列表。
	 *
	 * @param force {@code false} 只收未译条目（缺少/空白/与英文相同）；{@code true} 收全部英文键（由管理器保护手工锁并强制重译其余键）
	 */
	public static List<NamespaceJob> planNamespaces(ModInfo mod, boolean force) {
		// Phase 5：统一走增量规划（jar 口径：已有效翻译的 jar zh 键受保护，force 也不覆盖）
		return IncrementalPlanner.plan(mod, EffectiveTranslations.fromJarOnly(mod), force);
	}

	/** 按本协调器的规划器统计一批 Mod 的待译总条目（用于提交前判断有无任务）。 */
	public int countPlannedEntries(List<ModInfo> mods, boolean force) {
		int sum = 0;
		if (mods != null) {
			for (ModInfo mod : mods) {
				if (mod == null) {
					continue;
				}
				for (NamespaceJob job : planner.plan(mod, force)) {
					sum += job.entries().size();
				}
			}
		}
		return sum;
	}

	/** 某 Mod 在指定模式下的待译总条目数（跨 namespace 聚合）。 */
	public static int plannedEntryCount(ModInfo mod, boolean force) {
		int sum = 0;
		for (NamespaceJob job : planNamespaces(mod, force)) {
			sum += job.entries().size();
		}
		return sum;
	}

	// ------------------------------------------------------------------
	// 队列控制
	// ------------------------------------------------------------------

	/**
	 * 启动一轮翻译队列（后台执行，不阻塞调用线程）。
	 *
	 * @return 整个队列完成的 future；若已有队列在运行则返回 {@code null}（不启动新队列）
	 */
	public CompletableFuture<Void> start(List<ModInfo> mods, boolean force, String model) {
		if (mods == null || mods.isEmpty()) {
			state.setMessage("没有需要翻译的条目");
			return CompletableFuture.completedFuture(null);
		}
		if (!active.compareAndSet(false, true)) {
			return null;
		}
		cancelRequested = false;
		pauseRequested = false;
		CompletableFuture<Void> done = new CompletableFuture<>();
		currentRun = done;
		try {
			queueExecutor.execute(() -> {
				try {
					runLoop(List.copyOf(mods), force, model == null ? "" : model);
				} catch (Throwable t) {
					state.setStatus(GuiState.Status.FAILED);
					state.setError("翻译任务异常: " + describe(t));
					AiModLocalizer.LOGGER.error("[AI Mod Localizer] translation queue failed unexpectedly: {}", describe(t), t);
				} finally {
					active.set(false);
					done.complete(null);
				}
			});
		} catch (RuntimeException e) {
			active.set(false);
			done.completeExceptionally(e);
		}
		return done;
	}

	/** 当前是否已有队列在跑。 */
	public boolean isActive() {
		return active.get();
	}

	/** 最近一次启动的队列完成 future（未启动过则为已完成 future）。 */
	public CompletableFuture<Void> currentRun() {
		return currentRun;
	}

	/** 取消当前任务并停止队列（不再提交后续 namespace / Mod）；成功写出的部分译文仍会保留。 */
	public void cancel() {
		cancelRequested = true;
		pauseRequested = false;
		state.onModelResponse(); // 立即清除「等待模型响应」提示（在途请求取消后很快返回）
		translator.cancel();
	}

	/** 暂停：当前批次结束后挂起，直到 {@link #resume()}。 */
	public void pause() {
		pauseRequested = true;
		translator.pause();
		if (active.get()) {
			state.setStatus(GuiState.Status.PAUSED);
		}
	}

	/** 继续被暂停的任务。 */
	public void resume() {
		pauseRequested = false;
		translator.resume();
		if (active.get()) {
			state.setStatus(GuiState.Status.RUNNING);
		}
	}

	/** 关闭队列线程（测试清理用；关闭后不可再 start）。 */
	public void shutdown() {
		cancel();
		queueExecutor.shutdownNow();
	}

	// ------------------------------------------------------------------
	// 队列主循环（在 aiml-translation-queue 线程执行）
	// ------------------------------------------------------------------

	private void runLoop(List<ModInfo> mods, boolean force, String model) {
		translator.reset(); // 清掉上一轮的 cancelled/paused
		if (pauseRequested) {
			translator.pause();
		}
		List<String> allErrors = new ArrayList<>();
		state.setLastErrors(List.of());
		java.util.Map<String, Integer> writtenByNs = new java.util.concurrent.ConcurrentHashMap<>();
		boolean anyFailed = false;
		boolean cancelled = false;

		for (ModInfo mod : mods) {
			if (cancelRequested || Thread.currentThread().isInterrupted()) {
				cancelled = true;
				break;
			}
			List<NamespaceJob> jobs = planner.plan(mod, force);
			if (jobs.isEmpty()) {
				continue;
			}
			int totalEntries = 0;
			for (NamespaceJob job : jobs) {
				totalEntries += job.entries().size();
			}
			final int total = totalEntries;
			// Y3：本 Mod 各 namespace 的 key → 英文 sourceHash（供每批/收尾落盘时同步机译元数据 sidecar）
			Map<String, Map<String, String>> hashesByNs = new java.util.TreeMap<>();
			for (NamespaceJob hj : jobs) {
				Map<String, String> hs = new LinkedHashMap<>();
				for (Map.Entry<String, String> e : hj.entries().entrySet()) {
					hs.put(e.getKey(), TranslationCache.sourceHash(e.getValue()));
				}
				hashesByNs.put(hj.namespace(), hs);
			}
			state.startTask(mod.id(), model, total);
			if (pauseRequested) {
				state.setStatus(GuiState.Status.PAUSED);
			}

			// 聚合上下文：agg[0]=已完成累计，agg[1]=失败累计，agg[2]=已结束批次数，jobBatch[]=当前请求已上报到的批次序号
			int[] agg = new int[3];
			int[] jobBatch = new int[1];
			int[] modFailed = new int[1];
			boolean[] modWrote = new boolean[1];
			final String modId = mod.id();
			// 「正在等待模型响应」可见性：请求开始记等待起点，完成/超时/失败/取消/拆批时清除
			translator.setActivityListener(a -> {
				if ("request".equals(a.phase())) {
					state.onModelRequest(a.timeoutSeconds());
				} else {
					state.onModelResponse();
				}
			});
			translator.setBatchListener(p -> {
				// Phase 5「每批落盘」：该批成功的译文立即合并写入 zh_cn.ai.json（中途取消/崩溃/断电已译部分不丢）
				if (!p.translations().isEmpty()) {
					try {
						int fileTotal = sink.merge(p.namespace(), p.translations(),
								hashesByNs.getOrDefault(p.namespace(), Map.of()));
						writtenByNs.put(modId + "/" + p.namespace(), fileTotal);
						modWrote[0] = true;
					} catch (Exception e) {
						synchronized (allErrors) {
							allErrors.add(p.namespace() + ": 写入 zh_cn.ai.json 失败（每批落盘） - " + describe(e));
						}
						modFailed[0] = 1;
					}
				}
				jobBatch[0] = Math.max(jobBatch[0], p.batchIndex());
				int completed = agg[0] + p.completedKeys();
				int failed = agg[1] + p.failedKeys();
				int batchIdx = agg[2] + p.batchIndex();
				int batchCnt = agg[2] + p.batchCount();
				state.onBatchProgress(modId, batchIdx, batchCnt, completed, total, failed);
			});

			for (NamespaceJob job : jobs) {
				if (cancelRequested || Thread.currentThread().isInterrupted()) {
					cancelled = true;
					break;
				}
				jobBatch[0] = 0;
				TranslationManager.TranslateResult result;
				try {
					result = translator.translate(mod.id(), job.namespace(), job.entries(), force).join();
				} catch (RuntimeException e) {
					result = new TranslationManager.TranslateResult(Map.of(), job.entries().size(), 0, 0,
							job.entries().size(), false, List.of("翻译执行异常: " + describe(e)));
				}
				agg[2] += jobBatch[0];

				// 1) 收尾幂等合并最终结果（缓存命中项也在此写入；每批已写的键重复合并无副作用）
				Map<String, String> translations = result.translations();
				if (!translations.isEmpty()) {
					try {
						int fileTotal = sink.merge(job.namespace(), translations,
								hashesByNs.getOrDefault(job.namespace(), Map.of()));
						writtenByNs.put(mod.id() + "/" + job.namespace(), fileTotal);
						modWrote[0] = true;
					} catch (Exception e) {
						synchronized (allErrors) {
							allErrors.add(job.namespace() + ": 写入 zh_cn.ai.json 失败 - " + describe(e));
						}
						modFailed[0] = 1;
					}
				}

				agg[0] += result.completedKeys();
				agg[1] += result.failedKeys();
				synchronized (allErrors) {
					for (String err : result.errors()) {
						allErrors.add(job.namespace() + ": " + err);
					}
					state.setLastErrors(allErrors);
				}
				if (result.failedKeys() > 0) {
					anyFailed = true;
					modFailed[0] = 1;
				}
				if (result.cancelled()) {
					cancelled = true;
				}
				if (cancelled) {
					break;
				}
			}

			if (modFailed[0] != 0) {
				anyFailed = true; // 每批落盘失败等写盘错误也计为失败（该 Mod 不 markDone）
			}
			// 2) 单个 Mod 完成回调：仅当无失败/写盘错误/取消时 ok=true（调用方据此 markDone 基线）
			ModRunListener l = modRunListener;
			if (l != null) {
				try {
					l.onModFinished(mod, modFailed[0] == 0 && !cancelled && !cancelRequested);
				} catch (RuntimeException e) {
					synchronized (allErrors) {
						allErrors.add("完成回调异常: " + describe(e));
					}
				}
			}
			if (cancelled || cancelRequested) {
				cancelled = true;
				break;
			}
		}

		// 2.5) 资源包发布/启用/重载：整批队列结束后只调用一次（不在每个 Mod 结束后逐个重载，避免频繁重载资源包卡顿）；
		// 取消/失败/部分写入也照样发布一次（已写出的译文要进包）。内部自行调度到渲染线程。
		state.onModelResponse(); // 队列结束不再显示「等待模型响应」
		if (!writtenByNs.isEmpty()) {
			try {
				onOutputPublished.run();
			} catch (RuntimeException e) {
				synchronized (allErrors) {
					allErrors.add("发布资源包失败: " + describe(e));
					state.setLastErrors(allErrors);
				}
			}
		}

		// 4) 汇总最终状态与界面消息（写入键数 = 各 namespace 文件收尾后键数之和）
		int writtenKeys = 0;
		int writtenFiles = 0;
		for (Integer v : writtenByNs.values()) {
			if (v != null) {
				writtenKeys += v;
				writtenFiles++;
			}
		}
		if (cancelled || cancelRequested) {
			state.setStatus(GuiState.Status.CANCELLED);
			state.setMessage("翻译已取消（已写入 " + writtenKeys + " 个键）");
		} else if (anyFailed) {
			state.setStatus(GuiState.Status.FAILED);
			state.setError("翻译完成，但有失败条目；已写入 " + writtenKeys + " 个键（" + writtenFiles + " 个文件）");
		} else if (writtenKeys == 0) {
			state.setStatus(GuiState.Status.DONE);
			state.setMessage("没有需要翻译的条目");
		} else {
			state.setStatus(GuiState.Status.DONE);
			state.setMessage("翻译完成：已写入 " + writtenKeys + " 个键（" + writtenFiles + " 个命名空间文件）");
		}
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String msg = t.getMessage();
		String core = t.getClass().getSimpleName() + (msg == null || msg.isBlank() ? "" : ": " + msg);
		Throwable cause = t.getCause();
		if (cause != null && cause != t) {
			String cm = cause.getMessage();
			core += " <- " + cause.getClass().getSimpleName() + (cm == null || cm.isBlank() ? "" : ": " + cm);
		}
		return core.length() > 300 ? core.substring(0, 300) + "…" : core;
	}
}
