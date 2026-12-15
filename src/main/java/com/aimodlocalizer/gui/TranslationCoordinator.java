package com.aimodlocalizer.gui;

import com.aimodlocalizer.AiModLocalizer;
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
	}

	/** 译文落盘抽象：把某 namespace 的译文合并写盘并返回合并后总键数（测试可注入临时目录上的 {@link AiTranslationStore} 适配）。 */
	@FunctionalInterface
	public interface OutputSink {
		int merge(String namespace, Map<String, String> translations) throws Exception;
	}

	private final GuiState state;
	private final Translator translator;
	private final OutputSink sink;
	private final Runnable onOutputPublished;
	private final java.util.concurrent.ExecutorService queueExecutor;
	private final AtomicBoolean active = new AtomicBoolean(false);

	private volatile boolean cancelRequested = false;
	private volatile boolean pauseRequested = false;
	private volatile CompletableFuture<Void> currentRun = CompletableFuture.completedFuture(null);

	public TranslationCoordinator(GuiState state, Translator translator, OutputSink sink, Runnable onOutputPublished) {
		this.state = java.util.Objects.requireNonNull(state, "state");
		this.translator = java.util.Objects.requireNonNull(translator, "translator");
		this.sink = java.util.Objects.requireNonNull(sink, "sink");
		this.onOutputPublished = onOutputPublished == null ? () -> { } : onOutputPublished;
		this.queueExecutor = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "aiml-translation-queue");
			t.setDaemon(true);
			return t;
		});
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
		List<NamespaceJob> jobs = new ArrayList<>();
		if (mod == null || mod.namespaces() == null) {
			return jobs;
		}
		for (NamespaceInfo ns : mod.namespaces()) {
			if (ns == null || ns.namespace() == null || ns.namespace().isBlank()) {
				continue;
			}
			Map<String, String> entries = new LinkedHashMap<>();
			for (LanguageEntry entry : ns.entries()) {
				if (force || !entry.translated()) {
					entries.put(entry.key(), entry.englishValue());
				}
			}
			if (!entries.isEmpty()) {
				jobs.add(new NamespaceJob(ns.namespace(), entries));
			}
		}
		return jobs;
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
		int writtenKeys = 0;
		int writtenFiles = 0;
		boolean anyFailed = false;
		boolean cancelled = false;

		for (ModInfo mod : mods) {
			if (cancelRequested || Thread.currentThread().isInterrupted()) {
				cancelled = true;
				break;
			}
			List<NamespaceJob> jobs = planNamespaces(mod, force);
			if (jobs.isEmpty()) {
				continue;
			}
			int totalEntries = 0;
			for (NamespaceJob job : jobs) {
				totalEntries += job.entries().size();
			}
			final int total = totalEntries;
			state.startTask(mod.id(), model, total);
			if (pauseRequested) {
				state.setStatus(GuiState.Status.PAUSED);
			}

			// 聚合上下文：agg[0]=已完成累计，agg[1]=失败累计，agg[2]=已结束批次数，jobBatch[]=当前请求已上报到的批次序号
			int[] agg = new int[3];
			int[] jobBatch = new int[1];
			translator.setBatchListener(p -> {
				jobBatch[0] = Math.max(jobBatch[0], p.batchIndex());
				int completed = agg[0] + p.completedKeys();
				int failed = agg[1] + p.failedKeys();
				int batchIdx = agg[2] + p.batchIndex();
				int batchCnt = agg[2] + p.batchCount();
				state.onBatchProgress(mod.id(), batchIdx, batchCnt, completed, total, failed);
			});

			boolean modWrote = false;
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

				// 1) 成功部分（含缓存命中与已成功批次）立即落盘：失败/取消也不丢已译结果
				Map<String, String> translations = result.translations();
				if (!translations.isEmpty()) {
					try {
						sink.merge(job.namespace(), translations);
						writtenKeys += translations.size();
						writtenFiles++;
						modWrote = true;
					} catch (Exception e) {
						allErrors.add(job.namespace() + ": 写入 zh_cn.ai.json 失败 - " + describe(e));
						anyFailed = true;
					}
				}

				agg[0] += result.completedKeys();
				agg[1] += result.failedKeys();
				for (String err : result.errors()) {
					allErrors.add(job.namespace() + ": " + err);
				}
				state.setLastErrors(allErrors);
				if (result.failedKeys() > 0) {
					anyFailed = true;
				}
				if (result.cancelled()) {
					cancelled = true;
				}
				if (cancelled) {
					break;
				}
			}

			// 2) 该 Mod 至少写出了一个 namespace 文件 → 触发资源包发布/启用/重载（内部自行调度到渲染线程）
			if (modWrote) {
				try {
					onOutputPublished.run();
				} catch (RuntimeException e) {
					allErrors.add("发布资源包失败: " + describe(e));
					state.setLastErrors(allErrors);
				}
			}
			if (cancelled || cancelRequested) {
				cancelled = true;
				break;
			}
		}

		// 3) 汇总最终状态与界面消息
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
