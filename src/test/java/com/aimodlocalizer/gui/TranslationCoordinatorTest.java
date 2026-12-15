package com.aimodlocalizer.gui;

import com.aimodlocalizer.ai.TranslationCache;
import com.aimodlocalizer.ai.TranslationManager;
import com.aimodlocalizer.pack.TranslationInputLoader;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.TranslationStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link TranslationCoordinator} 测试（R2/R3）：按 namespace 分组、多 Mod 顺序队列、进度聚合、取消停止队列、
 * 失败/取消仍写成功部分、译文合并写入 zh_cn.ai.json。
 */
class TranslationCoordinatorTest {

	// ------------------------------------------------------------------
	// 测试夹具
	// ------------------------------------------------------------------

	private static LanguageEntry entry(String key, String en, String zh, boolean translated) {
		return new LanguageEntry(key, en, zh, translated);
	}

	private static NamespaceInfo ns(String namespace, LanguageEntry... entries) {
		List<LanguageEntry> list = List.of(entries);
		int en = list.size();
		int translated = (int) list.stream().filter(LanguageEntry::translated).count();
		return new NamespaceInfo(namespace, list, true, false, en, translated, en - translated,
				en - translated, 0, 0, 0, en == 0 ? 0.0 : translated / (double) en,
				translated == en ? TranslationStatus.COMPLETE : (translated == 0 ? TranslationStatus.UNTRANSLATED : TranslationStatus.PARTIAL));
	}

	private static ModInfo mod(String id, NamespaceInfo... namespaces) {
		List<NamespaceInfo> nsList = List.of(namespaces);
		int en = nsList.stream().mapToInt(NamespaceInfo::englishKeyCount).sum();
		int tr = nsList.stream().mapToInt(NamespaceInfo::translatedKeyCount).sum();
		return new ModInfo(id, id.toUpperCase() + " Name", "1.0.0", "fabric", "CLIENT", "", "", List.of(), null,
				"PATH", null, List.of("/tmp/" + id), nsList, en, tr, en - tr,
				en == 0 ? 0.0 : tr / (double) en, tr == en ? TranslationStatus.COMPLETE : TranslationStatus.UNTRANSLATED,
				List.of());
	}

	/** 可编程假翻译器：按 (modId, namespace) 返回脚本化结果，并记录调用顺序与 force 标志。 */
	private static class FakeTranslator implements TranslationCoordinator.Translator {
		record Call(String modId, String namespace, Map<String, String> entries, boolean force) {
		}

		/** 每次 translate 调用的脚本（按顺序消费）；未提供时默认把每个键翻成「译:英文」。 */
		final List<java.util.function.Function<Call, CompletableFuture<TranslationManager.TranslateResult>>> scripts = new ArrayList<>();
		final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
		final List<GuiState.Snapshot> snapshotsAtCall = Collections.synchronizedList(new ArrayList<>());
		final List<GuiState.Snapshot> snapshotsOnProgress = Collections.synchronizedList(new ArrayList<>());
		final List<Boolean> resetCalls = Collections.synchronizedList(new ArrayList<>());
		final AtomicInteger cancelCalls = new AtomicInteger();
		final AtomicInteger pauseCalls = new AtomicInteger();
		final AtomicInteger resumeCalls = new AtomicInteger();
		volatile GuiState state;
		volatile Consumer<TranslationManager.BatchProgress> listener;
		volatile boolean cancelledFlag = false;

		@Override
		public void reset() {
			resetCalls.add(true);
			cancelledFlag = false;
		}

		@Override
		public CompletableFuture<TranslationManager.TranslateResult> translate(String modId, String namespace,
				Map<String, String> entries, boolean force) {
			Call call = new Call(modId, namespace, new LinkedHashMap<>(entries), force);
			calls.add(call);
			if (state != null) {
				snapshotsAtCall.add(state.snapshot());
			}
			if (cancelledFlag) {
				return CompletableFuture.completedFuture(new TranslationManager.TranslateResult(
						Map.of(), entries.size(), 0, 0, 0, true, List.of()));
			}
			synchronized (scripts) {
				if (!scripts.isEmpty()) {
					return scripts.remove(0).apply(call);
				}
			}
			TranslationManager.TranslateResult result = echoResult(call);
			Consumer<TranslationManager.BatchProgress> l = listener;
			if (l != null) {
				l.accept(new TranslationManager.BatchProgress(call.modId(), call.namespace(), 1, 1, result.completedKeys(),
						call.entries().size(), result.failedKeys(), result.translations()));
				if (state != null) {
					snapshotsOnProgress.add(state.snapshot());
				}
			}
			return CompletableFuture.completedFuture(result);
		}

		static TranslationManager.TranslateResult echoResult(Call call) {
			LinkedHashMap<String, String> out = new LinkedHashMap<>();
			for (Map.Entry<String, String> e : call.entries().entrySet()) {
				out.put(e.getKey(), "译:" + e.getValue());
			}
			return new TranslationManager.TranslateResult(out, call.entries().size(), 0, out.size(), 0, false, List.of());
		}

		@Override
		public void setBatchListener(Consumer<TranslationManager.BatchProgress> listener) {
			this.listener = listener;
		}

		@Override
		public void cancel() {
			cancelledFlag = true;
			cancelCalls.incrementAndGet();
		}

		@Override
		public void pause() {
			pauseCalls.incrementAndGet();
		}

		@Override
		public void resume() {
			resumeCalls.incrementAndGet();
		}
	}

	private static List<String> keysOf(Path file) throws IOException {
		return new ArrayList<>(com.google.gson.JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
				.getAsJsonObject().keySet());
	}

	private static Map<String, String> jsonOf(Path file) throws IOException {
		Map<String, String> map = new LinkedHashMap<>();
		com.google.gson.JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
				.getAsJsonObject().entrySet().forEach(e -> map.put(e.getKey(), e.getValue().getAsString()));
		return map;
	}

	// ------------------------------------------------------------------
	// planNamespaces：按 namespace 分组（不再拿 modId 当 namespace）
	// ------------------------------------------------------------------

	@Test
	void planNamespacesUsesEachNamespaceAndOnlyUntranslatedEntries() {
		ModInfo m = mod("mymod",
				ns("alpha", entry("k1", "One", null, false), entry("k2", "Two", "二", true), entry("k3", "Three", null, false)),
				ns("beta", entry("k4", "Four", null, false)),
				ns("gamma", entry("k5", "Five", "五", true)));

		List<TranslationCoordinator.NamespaceJob> jobs = TranslationCoordinator.planNamespaces(m, false);
		assertEquals(2, jobs.size(), "gamma 全部已译不应产生任务");
		assertEquals("alpha", jobs.get(0).namespace());
		assertEquals(List.of("k1", "k3"), new ArrayList<>(jobs.get(0).entries().keySet()));
		assertEquals("One", jobs.get(0).entries().get("k1"));
		assertEquals("beta", jobs.get(1).namespace());
		assertEquals(List.of("k4"), new ArrayList<>(jobs.get(1).entries().keySet()));
		assertEquals(3, TranslationCoordinator.plannedEntryCount(m, false));
	}

	@Test
	void forcePlanTakesAllNonProtectedKeys() {
		// Phase 5 契约：jar 自带有效 zh_cn（受保护键）即使 force=true 也不覆盖；force 收其余全部键
		ModInfo m = mod("mymod",
				ns("alpha", entry("k1", "One", null, false), entry("k2", "Two", "二", true)),
				ns("beta", entry("k3", "Three", "三", true)));
		List<TranslationCoordinator.NamespaceJob> jobs = TranslationCoordinator.planNamespaces(m, true);
		assertEquals(1, jobs.size(), "所有键都受 jar 译文保护的 namespace 不产生任务");
		assertEquals("alpha", jobs.get(0).namespace());
		assertEquals(List.of("k1"), new ArrayList<>(jobs.get(0).entries().keySet()));
		assertEquals(1, TranslationCoordinator.plannedEntryCount(m, true));
		// force=false 时同样只收未有效翻译的 k1
		assertEquals(1, TranslationCoordinator.plannedEntryCount(m, false));
	}

	// ------------------------------------------------------------------
	// 多 namespace + 多 Mod 顺序队列：写盘 + 聚合进度
	// ------------------------------------------------------------------

	@Test
	void queueRunsModsInOrderAggregatesEntriesAndWritesEachNamespaceFile(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		translator.state = state;
		AtomicInteger publishCount = new AtomicInteger();
		AiTranslationStore store = new AiTranslationStore(dir);
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(), publishCount::incrementAndGet);

		ModInfo modA = mod("moda",
				ns("alpha", entry("k1", "One", null, false), entry("k2", "Two", "二", true), entry("k3", "Three", null, false)),
				ns("beta", entry("k4", "Four", null, false)));
		ModInfo modB = mod("modb", ns("modb", entry("k5", "Five", null, false)));

		CompletableFuture<Void> run = coordinator.start(List.of(modA, modB), false, "deepseek-chat");
		assertNotNull(run);
		run.get(10, TimeUnit.SECONDS);

		// 1) 调用顺序：ModA 先 alpha 后 beta，再 ModB 的 modb；namespace 用实际 ns 名而不是 modId
		assertEquals(3, translator.calls.size());
		assertEquals("moda/alpha", translator.calls.get(0).modId() + "/" + translator.calls.get(0).namespace());
		assertEquals("moda/beta", translator.calls.get(1).modId() + "/" + translator.calls.get(1).namespace());
		assertEquals("modb/modb", translator.calls.get(2).modId() + "/" + translator.calls.get(2).namespace());
		assertEquals(List.of("k1", "k3"), new ArrayList<>(translator.calls.get(0).entries().keySet()));
		assertFalse(translator.calls.get(0).force());

		// 2) 一个 Mod 多个 namespace：聚合总条目（modA = 2 + 1 = 3），不是每个 namespace 各自 startTask
		assertEquals("moda", translator.snapshotsAtCall.get(0).currentModId());
		assertEquals(3, translator.snapshotsAtCall.get(0).totalEntries(), "alpha 开始时应显示 ModA 聚合总数 2+1");
		assertEquals(3, translator.snapshotsAtCall.get(1).totalEntries(), "beta 开始时仍应是 ModA 聚合总数 3");
		assertEquals("modb", translator.snapshotsAtCall.get(2).currentModId());
		assertEquals(1, translator.snapshotsAtCall.get(2).totalEntries());

		// 3) 每个 namespace 的结果都写到了 <ns>/zh_cn.ai.json（用 ns 名做目录，不是 mod id）
		Map<String, String> alpha = jsonOf(dir.resolve("alpha").resolve("zh_cn.ai.json"));
		assertEquals(Map.of("k1", "译:One", "k3", "译:Three"), alpha, "已译的 k2 不应被重复写入/覆盖 AI 文件");
		assertEquals(Map.of("k4", "译:Four"), jsonOf(dir.resolve("beta").resolve("zh_cn.ai.json")));
		assertEquals(Map.of("k5", "译:Five"), jsonOf(dir.resolve("modb").resolve("zh_cn.ai.json")));
		assertFalse(Files.exists(dir.resolve("moda")));

		// 4) Phase 6-fix：资源包发布整批队列结束后只触发一次（不再每 Mod 重载一次）；2 个 Mod 共写出 4 个 namespace 文件仍只发布 1 次
		assertEquals(1, publishCount.get(), "整批翻译完成后只发布/重载一次资源包");

		// 5) 过程中进度聚合（R3 核心）：alpha 进度 2/3；beta 开始时在 2/3 基础上累加到 3/3（而不是重置成 1/1）；
		//    随后 modB 开始新任务才重置为 1/1
		assertEquals(3, translator.snapshotsOnProgress.size());
		GuiState.Snapshot p0 = translator.snapshotsOnProgress.get(0);
		assertEquals(2, p0.completedEntries());
		assertEquals(3, p0.totalEntries());
		assertEquals(1, p0.currentBatch());
		assertEquals(1, p0.batchCount());
		GuiState.Snapshot p1 = translator.snapshotsOnProgress.get(1);
		assertEquals(3, p1.completedEntries(), "跨 namespace 的已完成数应累加");
		assertEquals(3, p1.totalEntries(), "总条目数保持该 Mod 聚合值");
		assertEquals(2, p1.currentBatch(), "批次序号应累计（alpha 1 批 + beta 第 1 批 = 2）");
		GuiState.Snapshot p2 = translator.snapshotsOnProgress.get(2);
		assertEquals("modb", p2.currentModId());
		assertEquals(1, p2.completedEntries());
		assertEquals(1, p2.totalEntries());
		// 6) 终态：DONE，当前 Mod=modb（1/1），全局消息汇总写入 4 个键
		GuiState.Snapshot end = state.snapshot();
		assertEquals(GuiState.Status.DONE, end.status());
		assertEquals("modb", end.currentModId());
		assertEquals(1, end.completedEntries());
		assertEquals(0, end.failedEntries());
		assertEquals(1, end.totalEntries());
		assertFalse(state.isErrorMessage());
		assertTrue(state.message().contains("4"), state.message());
		assertTrue(translator.resetCalls.size() >= 1, "队列开始应先 reset 管理器取消标志");
		coordinator.shutdown();
	}

	// ------------------------------------------------------------------
	// 取消：当前 namespace 取消后不再提交后续 namespace / 后续 Mod，已有译文保留
	// ------------------------------------------------------------------

	@Test
	void cancelStopsRemainingNamespacesAndModsAndKeepsPartialTranslations(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		translator.state = state;
		AtomicInteger publishCount = new AtomicInteger();
		AiTranslationStore store = new AiTranslationStore(dir);
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(), publishCount::incrementAndGet);

		CompletableFuture<TranslationManager.TranslateResult> inFlight = new CompletableFuture<>();
		CountDownLatch started = new CountDownLatch(1);
		translator.scripts.add(call -> {
			started.countDown();
			return inFlight;
		});

		ModInfo modA = mod("moda",
				ns("alpha", entry("k1", "One", null, false), entry("k3", "Three", null, false)),
				ns("beta", entry("k4", "Four", null, false)));
		ModInfo modB = mod("modb", ns("modb", entry("k5", "Five", null, false)));

		CompletableFuture<Void> run = coordinator.start(List.of(modA, modB), false, "deepseek-chat");
		assertTrue(started.await(5, TimeUnit.SECONDS));
		coordinator.cancel();
		assertEquals(1, translator.cancelCalls.get(), "cancel 应转调底层 manager.cancel()");
		// 模拟 manager 被取消：当前请求以 cancelled=true 返回，并带上一批已成功的译文（k1）
		inFlight.complete(new TranslationManager.TranslateResult(
				Map.of("k1", "译:One"), 2, 1, 0, 1, true, List.of("alpha: 超时（>60s）")));
		run.get(10, TimeUnit.SECONDS);

		assertEquals(1, translator.calls.size(), "取消后不得再提交 beta 或 modB 的翻译请求");
		// 已成功的部分仍落盘
		assertEquals(Map.of("k1", "译:One"), jsonOf(dir.resolve("alpha").resolve("zh_cn.ai.json")));
		assertFalse(Files.exists(dir.resolve("beta").resolve("zh_cn.ai.json")));
		assertFalse(Files.exists(dir.resolve("modb").resolve("zh_cn.ai.json")));
		assertEquals(1, publishCount.get(), "取消后整批结束仍应发布一次已写出的内容（只一次）");
		GuiState.Snapshot end = state.snapshot();
		assertEquals(GuiState.Status.CANCELLED, end.status());
		assertTrue(state.message().contains("取消"), state.message());
		assertFalse(coordinator.isActive());
		coordinator.shutdown();
	}

	@Test
	void cancelBeforeFirstRequestStopsWholeQueue(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator() {
			@Override
			public CompletableFuture<TranslationManager.TranslateResult> translate(String modId, String namespace,
					Map<String, String> entries, boolean force) {
				// 第一个请求到达前就被取消：模拟 manager 拒绝了排队请求
				cancelledFlag = true;
				return super.translate(modId, namespace, entries, force);
			}
		};
		AiTranslationStore store = new AiTranslationStore(dir);
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(), () -> { });
		ModInfo modA = mod("moda", ns("alpha", entry("k1", "One", null, false)));
		ModInfo modB = mod("modb", ns("modb", entry("k5", "Five", null, false)));
		CompletableFuture<Void> run = coordinator.start(List.of(modA, modB), false, "m");
		run.get(10, TimeUnit.SECONDS);
		// 即使取消标志没被上层置位，底层返回 cancelled 也必须让队列立即停止
		assertEquals(1, translator.calls.size(), "第一个 namespace 返回 cancelled 后不得继续 modB");
		assertEquals(GuiState.Status.CANCELLED, state.snapshot().status());
		coordinator.shutdown();
	}

	// ------------------------------------------------------------------
	// 失败：仍写成功部分，终态 FAILED 并带错误明细
	// ------------------------------------------------------------------

	@Test
	void failedNamespaceStillWritesPartialTranslationsAndCollectsErrors(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		translator.state = state;
		AtomicInteger publishCount = new AtomicInteger();
		AiTranslationStore store = new AiTranslationStore(dir);
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(), publishCount::incrementAndGet);

		// alpha：k1 成功、k2 失败（超时）
		translator.scripts.add(call -> CompletableFuture.completedFuture(new TranslationManager.TranslateResult(
				Map.of("k1", "译:One"), 2, 0, 1, 1, false, List.of("超时（>60s）"))));
		ModInfo modA = mod("moda",
				ns("alpha", entry("k1", "One", null, false), entry("k2", "Two", null, false)),
				ns("beta", entry("k3", "Three", null, false)));

		coordinator.start(List.of(modA), false, "m").get(10, TimeUnit.SECONDS);

		assertEquals(2, translator.calls.size(), "alpha 有失败条目不应阻止同 Mod 的 beta 继续");
		assertEquals(Map.of("k1", "译:One"), jsonOf(dir.resolve("alpha").resolve("zh_cn.ai.json")), "失败时仍写成功部分");
		assertEquals(Map.of("k3", "译:Three"), jsonOf(dir.resolve("beta").resolve("zh_cn.ai.json")));
		GuiState.Snapshot end = state.snapshot();
		assertEquals(GuiState.Status.FAILED, end.status());
		assertEquals(1, end.failedEntries());
		assertEquals(2, end.completedEntries(), "alpha 成功 1 个 + beta 成功 1 个 = 2（失败的 k2 不计入完成）");
		assertEquals(3, end.totalEntries());
		assertTrue(state.isErrorMessage());
		assertTrue(state.lastErrors().stream().anyMatch(e -> e.contains("超时")), "errors=" + state.lastErrors());
		assertEquals(1, publishCount.get());
		coordinator.shutdown();
	}

	@Test
	void writeFailureIsReportedAsFailure(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> {
					throw new IOException("disk full");
				}, () -> { });
		ModInfo modA = mod("moda", ns("alpha", entry("k1", "One", null, false)));
		coordinator.start(List.of(modA), false, "m").get(10, TimeUnit.SECONDS);
		GuiState.Snapshot end = state.snapshot();
		assertEquals(GuiState.Status.FAILED, end.status());
		assertTrue(state.lastErrors().stream().anyMatch(e -> e.contains("写入 zh_cn.ai.json 失败")), "errors=" + state.lastErrors());
		coordinator.shutdown();
	}

	// ------------------------------------------------------------------
	// 同一时间只允许一个队列；force 透传；无任务时的提示
	// ------------------------------------------------------------------

	@Test
	void secondQueueIsRejectedWhileFirstIsRunning(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> 0, () -> { });
		CompletableFuture<TranslationManager.TranslateResult> gate = new CompletableFuture<>();
		CountDownLatch started = new CountDownLatch(1);
		translator.scripts.add(call -> {
			started.countDown();
			return gate;
		});
		ModInfo modA = mod("moda", ns("alpha", entry("k1", "One", null, false)));
		ModInfo modB = mod("modb", ns("modb", entry("k5", "Five", null, false)));

		CompletableFuture<Void> first = coordinator.start(List.of(modA), false, "m");
		assertTrue(started.await(5, TimeUnit.SECONDS));
		assertTrue(coordinator.isActive());
		assertNull(coordinator.start(List.of(modB), false, "m"), "已有队列在跑时应拒绝启动新队列");
		gate.complete(FakeTranslator.echoResult(translator.calls.get(0)));
		first.get(10, TimeUnit.SECONDS);
		assertFalse(coordinator.isActive());
		assertEquals(1, translator.calls.size(), "被拒绝的 modB 不应被翻译");
		coordinator.shutdown();
	}

	@Test
	void forceFlagIsPassedThroughToTranslator(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> 0, () -> { });
		ModInfo modA = mod("moda", ns("alpha", entry("k1", "One", "一", true), entry("k2", "Two", null, false)));
		coordinator.start(List.of(modA), true, "m").get(10, TimeUnit.SECONDS);
		assertEquals(1, translator.calls.size());
		assertTrue(translator.calls.get(0).force(), "force=true 必须透传给 TranslationManager");
		// force：包含非受保护键（k2 无有效 jar/human 译文则收录；k1 有有效 jar 译文「一」受保护排除）
		assertEquals(List.of("k2"), new ArrayList<>(translator.calls.get(0).entries().keySet()), "force 不得覆盖受保护译文");
		coordinator.shutdown();
	}

	@Test
	void emptyModsSetMessageWithoutRunning(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> 0, () -> { });
		ModInfo nothing = mod("empty", ns("alpha", entry("k1", "One", "一", true)));
		coordinator.start(List.of(nothing), false, "m").get(5, TimeUnit.SECONDS);
		assertEquals(0, translator.calls.size());
		assertEquals(GuiState.Status.DONE, state.snapshot().status());
		assertTrue(state.message().contains("没有需要翻译"), state.message());
		coordinator.shutdown();
	}

	// ------------------------------------------------------------------
	// Phase 5：每批落盘 + 中断恢复（翻一半取消/崩溃，重启只补剩余键）
	// ------------------------------------------------------------------

	@Test
	void perBatchWritePersistsProgressWhenTaskCancelledMidwayAndRestartTranslatesOnlyRemaining(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator firstRun = new FakeTranslator();
		firstRun.state = state;
		AiTranslationStore store = new AiTranslationStore(dir);
		TranslationCoordinator coordinator1 = new TranslationCoordinator(state, firstRun,
				(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(), () -> { });
		ModInfo mod = mod("mymod", ns("mymod",
				entry("k1", "One", null, false), entry("k2", "Two", null, false), entry("k3", "Three", null, false)));
		// 第一批（k1）成功后请求被取消（模拟中途关游戏/取消）：脚本手动上报带译文的 BatchProgress，再返回 cancelled
		firstRun.scripts.add(call -> {
			firstRun.listener.accept(new TranslationManager.BatchProgress("mymod", "mymod", 1, 3, 1, 3, 0,
					Map.of("k1", "译:One")));
			return CompletableFuture.completedFuture(new TranslationManager.TranslateResult(
					Map.of(), 3, 0, 0, 0, true, List.of()));
		});
		coordinator1.start(List.of(mod), false, "m").get(10, TimeUnit.SECONDS);
		assertEquals(GuiState.Status.CANCELLED, state.snapshot().status());
		assertEquals(Map.of("k1", "译:One"), jsonOf(dir.resolve("mymod").resolve("zh_cn.ai.json")),
				"取消/中断前已完成批次必须已落盘");
		coordinator1.shutdown();

		// 「重启」：从磁盘重新加载翻译输入（人工 zh_cn.json + 机译 zh_cn.ai.json）计算有效翻译 → 只补剩余 k2、k3
		TranslationInputLoader.LoadResult loaded = new TranslationInputLoader().load(dir);
		ModInfo modAfter = mod("mymod", ns("mymod",
				entry("k1", "One", null, false), entry("k2", "Two", null, false), entry("k3", "Three", null, false)));
		EffectiveTranslations.ModEffective eff = EffectiveTranslations.forMod(modAfter, loaded, null);
		assertEquals(List.of("k2", "k3"), eff.pendingKeys(), "有效已译含 ai.json 中的 k1 → 剩余 k2/k3");

		GuiState state2 = new GuiState();
		FakeTranslator secondRun = new FakeTranslator();
		secondRun.state = state2;
		TranslationCoordinator coordinator2 = new TranslationCoordinator(state2, secondRun,
				(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(), () -> { },
				(m, force) -> IncrementalPlanner.plan(m, eff, Set.of(), force));
		AtomicInteger doneOk = new AtomicInteger(-1);
		coordinator2.setModRunListener((m, ok) -> doneOk.set(ok ? 1 : 0));
		coordinator2.start(List.of(modAfter), false, "m").get(10, TimeUnit.SECONDS);

		assertEquals(1, secondRun.calls.size(), "重启后只发一次请求（单 namespace）");
		assertEquals(List.of("k2", "k3"), new ArrayList<>(secondRun.calls.get(0).entries().keySet()),
				"重启只补剩余 k2/k3，不重复翻译已完成 k1");
		Map<String, String> finalAi = jsonOf(dir.resolve("mymod").resolve("zh_cn.ai.json"));
		assertEquals(Map.of("k1", "译:One", "k2", "译:Two", "k3", "译:Three"), finalAi, "合并写回保留旧键并补齐剩余");
		assertEquals(1, doneOk.get(), "全部成功完成 → 回调 ok=true（调用方据此 markDone 基线）");
		assertEquals(GuiState.Status.DONE, state2.snapshot().status());
		coordinator2.shutdown();
	}

	@Test
	void failedModIsNotReportedAsOkAndKeepsExistingAiTranslations(@TempDir Path dir) throws Exception {
		GuiState state = new GuiState();
		FakeTranslator translator = new FakeTranslator();
		translator.state = state;
		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("mymod", Map.of("k1", "旧译One", "k2", "旧译Two"));
		TranslationCoordinator coordinator = new TranslationCoordinator(state, translator,
				(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(), () -> { });
		AtomicInteger doneOk = new AtomicInteger(-1);
		coordinator.setModRunListener((m, ok) -> doneOk.set(ok ? 1 : 0));
		// k1 重译失败（返回空译文，failed=1）、k2 成功：失败的 k1 不得丢失旧机译
		translator.scripts.add(call -> CompletableFuture.completedFuture(new TranslationManager.TranslateResult(
				Map.of("k2", "新译Two"), 2, 0, 1, 1, false, List.of("超时（>60s）"))));
		ModInfo mod = mod("mymod", ns("mymod", entry("k1", "One!", null, false), entry("k2", "Two!", null, false)));
		coordinator.start(List.of(mod), false, "m").get(10, TimeUnit.SECONDS);
		assertEquals(0, doneOk.get(), "有失败条目 → 不回调 ok（不 markDone，下次重试补翻）");
		assertEquals(GuiState.Status.FAILED, state.snapshot().status());
		Map<String, String> ai = jsonOf(dir.resolve("mymod").resolve("zh_cn.ai.json"));
		assertEquals("旧译One", ai.get("k1"), "失败键保留 ai.json 旧值，不删除已有译文");
		assertEquals("新译Two", ai.get("k2"));
		coordinator.shutdown();
	}

	@Test
	void modifiedRetryAfterPartialSuccessOnlyRequestsFailedKey(@TempDir Path dir) throws Exception {
		// Y3：两键英文都变了；上次 k1 成功、k2 失败（基线未推进）→ 重试只请求 k2，k1 不重复花钱
		ModInfo oldMod = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		ModStateStore state = ModStateStore.inMemory();
		state.markDone("m", "1.0", ModStateStore.snapshotsOf(oldMod), 1L);
		ModInfo newMod = TestMods.mod("m", "1.1", TestMods.ns("m", TestMods.en("k1", "One!"), TestMods.en("k2", "Two!")));

		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("m", Map.of("k1", "旧一", "k2", "旧二"),
				Map.of("k1", TranslationCache.sourceHash("One"), "k2", TranslationCache.sourceHash("Two")));
		TranslationCoordinator.OutputSink sink = new TranslationCoordinator.OutputSink() {
			@Override
			public int merge(String ns, Map<String, String> tr) throws Exception {
				return store.mergeAndWrite(ns, tr).totalKeys();
			}

			@Override
			public int merge(String ns, Map<String, String> tr, Map<String, String> hashes) throws Exception {
				return store.mergeAndWrite(ns, tr, hashes).totalKeys();
			}
		};
		TranslationCoordinator.JobPlanner planner = (mod, force) -> {
			TranslationInputLoader.LoadResult loaded = new TranslationInputLoader().load(dir);
			ModStateStore.ModRecord base = state.get(mod.id()).orElse(null);
			EffectiveTranslations.ModEffective eff = EffectiveTranslations.forMod(mod, loaded, base, EffectiveTranslations.globalEnKeysOf(mod));
			java.util.Set<String> modified = new java.util.TreeSet<>();
			for (java.util.Set<String> ks : ModDiffs.modifiedKeysByNamespace(mod, base).values()) {
				modified.addAll(ks);
			}
			java.util.Map<String, java.util.Map<String, String>> meta = new java.util.TreeMap<>();
			for (com.aimodlocalizer.scanner.model.NamespaceInfo ns : mod.namespaces()) {
				meta.put(ns.namespace(), store.readSourceHashes(ns.namespace()));
			}
			return IncrementalPlanner.plan(mod, eff, modified, force, meta);
		};

		// 第一次：k1 成功、k2 失败（超时）
		GuiState state1 = new GuiState();
		FakeTranslator t1 = new FakeTranslator();
		t1.state = state1;
		t1.scripts.add(call -> {
			assertEquals(List.of("k1", "k2"), new ArrayList<>(call.entries().keySet()));
			return CompletableFuture.completedFuture(new TranslationManager.TranslateResult(
					Map.of("k1", "新一"), 2, 0, 1, 1, false, List.of("k2: 超时（>60s）")));
		});
		TranslationCoordinator c1 = new TranslationCoordinator(state1, t1, sink, () -> { }, planner);
		AtomicInteger done1 = new AtomicInteger(-1);
		c1.setModRunListener((m, ok) -> done1.set(ok ? 1 : 0));
		c1.start(List.of(newMod), false, "model").get(10, TimeUnit.SECONDS);
		assertEquals(GuiState.Status.FAILED, state1.snapshot().status());
		assertEquals(0, done1.get(), "有失败不 markDone（基线与 meta 中 k2 仍是旧英文）");
		assertEquals("新一", jsonOf(dir.resolve("m").resolve(AiTranslationStore.AI_FILE)).get("k1"));
		assertEquals("旧二", jsonOf(dir.resolve("m").resolve(AiTranslationStore.AI_FILE)).get("k2"));
		assertEquals(TranslationCache.sourceHash("One!"), store.readSourceHashes("m").get("k1"));
		assertEquals(TranslationCache.sourceHash("Two"), store.readSourceHashes("m").get("k2"), "失败键 meta 保持旧英文哈希");
		c1.shutdown();

		// 重试（模拟重启后重扫/重试）：基线未推进仍为旧英文 → modified 仍含 k1,k2；
		// 但 k1 的 meta 已对应当前英文 → 只请求 k2
		GuiState state2 = new GuiState();
		FakeTranslator t2 = new FakeTranslator();
		t2.state = state2;
		TranslationCoordinator c2 = new TranslationCoordinator(state2, t2, sink, () -> { }, planner);
		AtomicInteger done2 = new AtomicInteger(-1);
		c2.setModRunListener((m, ok) -> done2.set(ok ? 1 : 0));
		c2.start(List.of(newMod), false, "model").get(10, TimeUnit.SECONDS);
		assertEquals(1, t2.calls.size());
		assertEquals(List.of("k2"), new ArrayList<>(t2.calls.get(0).entries().keySet()), "重试只请求失败键 k2，不再重复请求 k1");
		assertEquals("新一", jsonOf(dir.resolve("m").resolve(AiTranslationStore.AI_FILE)).get("k1"), "已成功译文保留");
		assertEquals("译:Two!", jsonOf(dir.resolve("m").resolve(AiTranslationStore.AI_FILE)).get("k2"));
		assertEquals(1, done2.get(), "全部成功后回调 ok");
		assertEquals(GuiState.Status.DONE, state2.snapshot().status());
		c2.shutdown();
	}
}
