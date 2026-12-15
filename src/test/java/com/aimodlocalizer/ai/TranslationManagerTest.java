package com.aimodlocalizer.ai;

import com.google.gson.JsonObject;
import com.aimodlocalizer.gui.AiTranslationStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link TranslationManager} 集成测试：本地 mock OpenAI 端点，验证真实 HTTP 往返与各失败/取消/缓存场景。 */
class TranslationManagerTest {

	private static AIConfig config(String url, int timeoutSeconds, int maxRetries, int batchSize) {
		return new AIConfig(AIProviderType.OPENAI, url, "", "test-model", 0.3, 4096, timeoutSeconds, maxRetries, batchSize);
	}

	private static AIConfig config(String url, int timeoutSeconds, int maxRetries, int batchSize, int concurrency) {
		return new AIConfig(AIProviderType.OPENAI, url, "", "test-model", 0.3, 4096, timeoutSeconds, maxRetries, batchSize, concurrency);
	}

	private static Map<String, String> entries() {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		m.put("item.apple", "Apple");
		m.put("item.sword", "Diamond %s Sword");
		return m;
	}

	private static String translationsContent() {
		JsonObject o = new JsonObject();
		o.addProperty("item.apple", "苹果");
		o.addProperty("item.sword", "钻石 %s 剑");
		return MockOpenAiServer.contentOf(o);
	}

	private static TranslationManager.TranslateRequest request() {
		return new TranslationManager.TranslateRequest("mymod", "mymod", "zh_cn", entries());
	}

	@Test
	void endToEndTranslationPreservesKeysAndPlaceholders() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) ->
				MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(translationsContent())))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 1, 50),
					new TranslationCache(), null, Throttler.disabled());
			TranslationManager.TranslateResult result = manager.translate(request()).get(30, TimeUnit.SECONDS);

			assertEquals(2, result.totalKeys());
			assertEquals(2, result.translatedKeys());
			assertEquals(0, result.failedKeys());
			assertFalse(result.cancelled());
			assertTrue(result.errors().isEmpty());
			// key 保留、中文输出、占位符保留
			assertEquals("苹果", result.translations().get("item.apple"));
			assertEquals("钻石 %s 剑", result.translations().get("item.sword"));
			assertEquals(1, server.requestCount());
			manager.close();
		}
	}

	@Test
	void retriesOnFailureThenSucceeds() throws Exception {
		AtomicInteger attempts = new AtomicInteger();
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) -> {
			if (attempts.incrementAndGet() <= 2) {
				return MockOpenAiServer.Response.error(500, "boom");
			}
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(translationsContent()));
		})) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 2, 50),
					new TranslationCache(), null, Throttler.disabled());
			TranslationManager.TranslateResult result = manager.translate(request()).get(30, TimeUnit.SECONDS);

			assertEquals(2, result.translatedKeys());
			assertEquals(0, result.failedKeys());
			assertEquals(3, server.requestCount()); // 2 次失败 + 1 次成功
			manager.close();
		}
	}

	@Test
	void timesOutOnSlowServer() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) -> {
			Thread.sleep(3000);
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(translationsContent()));
		})) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 1, 0, 50),
					new TranslationCache(), null, Throttler.disabled());
			TranslationManager.TranslateResult result = manager.translate(request()).get(15, TimeUnit.SECONDS);

			assertEquals(2, result.failedKeys());
			assertEquals(0, result.translatedKeys());
			// 超时走「超时」分类分支，而非普通「翻译失败」
			assertTrue(result.errors().stream().anyMatch(s -> s.contains("超时")), "errors=" + result.errors());
			assertTrue(result.errors().stream().noneMatch(s -> s.contains("翻译失败")), "errors=" + result.errors());
			manager.close();
		}
	}

	@Test
	void cancelStopsInFlightRequest() throws Exception {
		CountDownLatch requestReceived = new CountDownLatch(1);
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) -> {
			Thread.sleep(5000);
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(translationsContent()));
		})) {
			server.setOnRequest(requestReceived);
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 50),
					new TranslationCache(), null, Throttler.disabled());

			CompletableFuture<TranslationManager.TranslateResult> future = manager.translate(request());
			assertTrue(requestReceived.await(10, TimeUnit.SECONDS));
			manager.cancel();
			TranslationManager.TranslateResult result = future.get(10, TimeUnit.SECONDS);

			assertTrue(result.cancelled());
			manager.close();
		}
	}

	@Test
	void cacheHitAvoidsSecondNetworkCall() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) ->
				MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(translationsContent())))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 1, 50),
					new TranslationCache(), null, Throttler.disabled());

			TranslationManager.TranslateResult first = manager.translate(request()).get(30, TimeUnit.SECONDS);
			assertEquals(2, first.translatedKeys());
			int requestsAfterFirst = server.requestCount();

			TranslationManager.TranslateResult second = manager.translate(request()).get(30, TimeUnit.SECONDS);
			assertEquals(0, second.translatedKeys());
			assertEquals(2, second.cachedKeys());
			assertEquals(requestsAfterFirst, server.requestCount()); // 第二次不触发网络
			assertEquals("苹果", second.translations().get("item.apple"));
			manager.close();
		}
	}

	@Test
	void reportsProgressPerBatch() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) -> {
			// batchSize=1 时每次请求只含一个 key，按请求内容动态返回对应译文，保证 key 集合一致
			JsonObject translations = new JsonObject();
			if (b.contains("item.apple")) {
				translations.addProperty("item.apple", "苹果");
			} else {
				translations.addProperty("item.sword", "钻石 %s 剑");
			}
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(MockOpenAiServer.contentOf(translations)));
		})) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			AtomicInteger lastCompleted = new AtomicInteger(-1);
			// 并发度固定为 1（严格串行、进度按批次 1→2 单调递增）；并发路径的进度语义由 parallelBatches... 测试覆盖
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 1, 1, 1),
					new TranslationCache(), (completed, total, failed) -> lastCompleted.set(completed), Throttler.disabled());
			TranslationManager.TranslateResult result = manager.translate(request()).get(30, TimeUnit.SECONDS);
			assertEquals(2, result.translatedKeys());
			assertEquals(2, lastCompleted.get());
			manager.close();
		}
	}

	// ------------------------------------------------------------------
	// 修复批次并发：同 namespace 内多批并行（默认并发 3，上限 8），并发度=1 保持原行为
	// ------------------------------------------------------------------

	@Test
	void parallelBatchesRunConcurrentlyAndAreFasterThanSerial() throws Exception {
		// 3 批（batchSize=1、3 个键），每请求 300ms：并发 3 → 总耗时约 300~600ms（串行需 900ms+），峰值并发 >= 2
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(300))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 1, 3),
					new TranslationCache(), null, Throttler.disabled());
			java.util.concurrent.atomic.AtomicInteger progressCalls = new java.util.concurrent.atomic.AtomicInteger();
			java.util.concurrent.atomic.AtomicInteger lastBatchIndex = new java.util.concurrent.atomic.AtomicInteger();
			java.util.List<Integer> batchIndices = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
			java.util.concurrent.atomic.AtomicInteger lastCompleted = new java.util.concurrent.atomic.AtomicInteger();
			manager.setBatchProgressListener(p -> {
				progressCalls.incrementAndGet();
				batchIndices.add(p.batchIndex());
				// 并发回调可能乱序到达：用原子 max 而不是 get/set 组合（lastCompleted 同理，否则可能被更早完成的批次的回调覆盖）
				lastBatchIndex.accumulateAndGet(p.batchIndex(), Math::max);
				lastCompleted.accumulateAndGet(p.completedKeys(), Math::max);
				assertEquals(1, p.translations().size(), "每批回调带本批译文");
			});

			long startNanos = System.nanoTime();
			TranslationManager.TranslateResult result = manager.translate(
					new TranslationManager.TranslateRequest("parmod", "parmod", "zh_cn", threeEntries())).get(30, TimeUnit.SECONDS);
			long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

			assertEquals(3, result.translatedKeys());
			assertEquals(0, result.failedKeys());
			assertTrue(result.errors().isEmpty(), result.errors().toString());
			assertEquals("译:One", result.translations().get("k1"));
			assertEquals("译:Two", result.translations().get("k2"));
			assertEquals("译:Three", result.translations().get("k3"));
			assertEquals(3, server.requestCount());
			assertTrue(server.peakConcurrency() >= 2, "批次应并发发出，峰值并发=" + server.peakConcurrency());
			// 串行 3×300=900ms；并发 3 应明显更快（留 CI 抖动余量：< 850ms 且 > 250ms）
			assertTrue(elapsedMs < 850L, "并发翻译应明显快于串行（应 <850ms），实际=" + elapsedMs + "ms");
			assertTrue(elapsedMs >= 250L, "不可能比单个请求还快，实际=" + elapsedMs + "ms");
			assertEquals(3, progressCalls.get(), "每批一次进度回调");
			assertEquals(3, lastBatchIndex.get(), "batchIndex 应覆盖 1..3");
			assertTrue(batchIndices.containsAll(java.util.List.of(1, 2, 3)), "batchIndex=" + batchIndices);
			assertEquals(3, lastCompleted.get(), "回调中观察到的最大 completed 应为 3");
			System.out.println("[perf-evidence] concurrency=3 batches=3 keys=3 reqDelayMs=300 elapsedMs=" + elapsedMs
					+ " peakServerConcurrency=" + server.peakConcurrency() + " serialBaselineMs=" + (3 * 300));
			manager.close();
		}
	}

	@Test
	void concurrencyOneStaysStrictlySerial() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(120))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 1, 1),
					new TranslationCache(), null, Throttler.disabled());
			long startNanos = System.nanoTime();
			TranslationManager.TranslateResult result = manager.translate(
					new TranslationManager.TranslateRequest("sermod", "sermod", "zh_cn", threeEntries())).get(30, TimeUnit.SECONDS);
			long serialMs = (System.nanoTime() - startNanos) / 1_000_000L;
			assertEquals(3, result.translatedKeys());
			assertEquals(1, server.peakConcurrency(), "并发度=1 时必须严格串行（峰值并发 1）");
			System.out.println("[perf-evidence] concurrency=1 batches=3 keys=3 reqDelayMs=120 elapsedMs=" + serialMs
					+ " peakServerConcurrency=" + server.peakConcurrency() + " (strict serial, elapsed >= 360ms)");
			assertTrue(serialMs >= 340L, "串行 3×120ms 应 >= 360ms（留余量），实际=" + serialMs + "ms");
			manager.close();
		}
	}

	@Test
	void parallelBatchesDoNotLoseCacheEntries() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(60))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationCache cache = new TranslationCache();
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 1, 3),
					cache, null, Throttler.disabled());
			TranslationManager.TranslateResult result = manager.translate(
					new TranslationManager.TranslateRequest("cachepar", "cachepar", "zh_cn", threeEntries())).get(30, TimeUnit.SECONDS);
			assertEquals(3, result.translatedKeys());
			// 并发下 3 个批次线程同时 cache.put：必须全部落进缓存，不能被 LinkedHashMap 并发写坏/丢条目
			assertEquals(3, cache.size(), "并发批次写入后缓存条目数应为 3");
			int requestsBefore = server.requestCount();
			TranslationManager.TranslateResult second = manager.translate(
					new TranslationManager.TranslateRequest("cachepar", "cachepar", "zh_cn", threeEntries())).get(30, TimeUnit.SECONDS);
			assertEquals(0, second.translatedKeys());
			assertEquals(3, second.cachedKeys(), "第二次应全部命中缓存");
			assertEquals(requestsBefore, server.requestCount(), "命中缓存不应再联网");
			manager.close();
		}
	}

	@Test
	void concurrencyIsClampedToRange() {
		assertEquals(3, AIConfig.DEFAULT_CONCURRENCY);
		assertEquals(3, new AIConfig(AIProviderType.OPENAI, "http://x", "", "m", 0.3, 4096, 30, 1, 50).concurrency(),
				"旧 9 参构造默认并发度 3");
		assertEquals(1, new AIConfig(AIProviderType.OPENAI, "http://x", "", "m", 0.3, 4096, 30, 1, 50, 0).concurrency(), "低于 1 夹紧到 1");
		assertEquals(1, new AIConfig(AIProviderType.OPENAI, "http://x", "", "m", 0.3, 4096, 30, 1, 50, -5).concurrency());
		assertEquals(8, new AIConfig(AIProviderType.OPENAI, "http://x", "", "m", 0.3, 4096, 30, 1, 50, 99).concurrency(), "高于 8 夹紧到 8");
		assertEquals(5, new AIConfig(AIProviderType.OPENAI, "http://x", "", "m", 0.3, 4096, 30, 1, 50, 5).concurrency());
	}

	// ------------------------------------------------------------------
	// Phase 4：pause / resume / force 重译
	// ------------------------------------------------------------------

	private static MockOpenAiServer.Responder echoTranslator(long delayMs) {
		return (p, m, b, a) -> {
			if (delayMs > 0) {
				Thread.sleep(delayMs);
			}
			JsonObject entries = extractEntries(b);
			JsonObject translations = new JsonObject();
			for (String key : entries.keySet()) {
				translations.addProperty(key, "译:" + entries.get(key).getAsString());
			}
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(MockOpenAiServer.contentOf(translations)));
		};
	}

	private static JsonObject extractEntries(String body) {
		JsonObject root = com.google.gson.JsonParser.parseString(body).getAsJsonObject();
		String userContent = root.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString();
		int start = userContent.indexOf('{');
		int end = userContent.lastIndexOf('}');
		return com.google.gson.JsonParser.parseString(userContent.substring(start, end + 1)).getAsJsonObject();
	}

	private static void waitForRequests(MockOpenAiServer server, int minCount, long timeoutMs) throws InterruptedException {
		long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
		while (server.requestCount() < minCount && System.nanoTime() < deadline) {
			Thread.sleep(10L);
		}
	}

	private static Map<String, String> threeEntries() {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		m.put("k1", "One");
		m.put("k2", "Two");
		m.put("k3", "Three");
		return m;
	}

	@Test
	void pauseHaltsBetweenBatchesAndResumeContinues() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(300))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			// 暂停语义按批次边界：这里显式并发度=1（串行）以验证「暂停后不再发起新批次」
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 1, 1, 1),
					new TranslationCache(), null, Throttler.disabled());
			CompletableFuture<TranslationManager.TranslateResult> future = manager.translate(
					new TranslationManager.TranslateRequest("pausemod", "pausemod", "zh_cn", threeEntries()));
			waitForRequests(server, 1, 5000);
			manager.pause();
			Thread.sleep(400);
			int countWhilePaused = server.requestCount();
			assertEquals(1, countWhilePaused, "暂停后不应继续发起新批次请求");
			assertTrue(manager.isPaused());
			manager.resume();
			TranslationManager.TranslateResult result = future.get(30, TimeUnit.SECONDS);
			assertEquals(3, result.translatedKeys());
			assertFalse(result.cancelled());
			assertEquals(3, server.requestCount());
			manager.close();
		}
	}

	@Test
	void cancelWhilePausedTerminates() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(200))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			// 并发度=1（串行）验证「暂停后取消不再继续后续批次」；并发路径的取消语义见 parallelBatchesCancelStopsSubmittingNewBatches
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 1, 1),
					new TranslationCache(), null, Throttler.disabled());
			CompletableFuture<TranslationManager.TranslateResult> future = manager.translate(
					new TranslationManager.TranslateRequest("cancelmod", "cancelmod", "zh_cn", threeEntries()));
			waitForRequests(server, 1, 5000);
			manager.pause();
			Thread.sleep(450);
			manager.cancel();
			TranslationManager.TranslateResult result = future.get(10, TimeUnit.SECONDS);
			assertTrue(result.cancelled());
			assertTrue(result.translatedKeys() <= 1, "取消后不应继续完成后续批次");
			assertTrue(server.requestCount() <= 1, "取消后不应再发起新请求");
			manager.close();
		}
	}

	@Test
	void parallelBatchesCancelStopsSubmittingNewBatchesAndKeepsCompleted() throws Exception {
		// 并发 2、5 批（batchSize=1、5 个键）、每请求 300ms：开始后很快 cancel → 不应提交完全部 5 批，且已成功批次保留
		LinkedHashMap<String, String> five = new LinkedHashMap<>();
		for (int i = 1; i <= 5; i++) {
			five.put("p" + i, "Value " + i);
		}
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(300))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationCache cache = new TranslationCache();
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 1, 2),
					cache, null, Throttler.disabled());
			CompletableFuture<TranslationManager.TranslateResult> future = manager.translate(
					new TranslationManager.TranslateRequest("pcancel", "pcancel", "zh_cn", five));
			waitForRequests(server, 2, 5000);
			manager.cancel();
			TranslationManager.TranslateResult result = future.get(15, TimeUnit.SECONDS);
			assertTrue(result.cancelled(), "取消后结果应标记 cancelled");
			assertTrue(server.requestCount() <= 4, "取消后不应把所有批次都提交出去，实际请求=" + server.requestCount());
			assertTrue(result.translatedKeys() + result.failedKeys() <= 5);
			assertEquals(result.translatedKeys(), result.translations().size(), "保留的成功译文数应与 translatedKeys 一致");
			manager.close();
		}
	}

	@Test
	void forceRetranslatesNonManualKeysAndProtectsManualLocked() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(0))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationCache cache = new TranslationCache();
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 1, 50),
					cache, null, Throttler.disabled());
			Map<String, String> input = new LinkedHashMap<>();
			input.put("k1", "One");
			input.put("k2", "Two");
			TranslationManager.TranslateRequest req =
					new TranslationManager.TranslateRequest("forcemod", "forcemod", "zh_cn", input);

			TranslationManager.TranslateResult first = manager.translate(req).get(30, TimeUnit.SECONDS);
			assertEquals(2, first.translatedKeys());
			assertEquals(0, first.cachedKeys());
			assertEquals("译:One", first.translations().get("k1"));

			// 模拟用户手工编辑 k2 → manualLocked
			cache.markManualLocked("forcemod", "forcemod", "k2", "Two", "zh_cn", "test-model",
					PromptRules.PROMPT_VERSION, "手工二");

			TranslationManager.TranslateResult forced = manager.translate(req, true).get(30, TimeUnit.SECONDS);
			assertEquals(1, forced.cachedKeys(), "手工锁定的 k2 应走缓存保护");
			assertEquals(1, forced.translatedKeys(), "非手工锁定的 k1 应被强制重译");
			assertEquals("译:One", forced.translations().get("k1"));
			assertEquals("手工二", forced.translations().get("k2"), "手工编辑的中文不得被 AI 覆盖");
			assertEquals(2, server.requestCount());

			// 普通（非 force）第二次调用：全部走缓存（k1 已由 force 重译写回，k2 手工锁）
			TranslationManager.TranslateResult normal = manager.translate(req).get(30, TimeUnit.SECONDS);
			assertEquals(0, normal.translatedKeys());
			assertEquals(2, normal.cachedKeys());
			assertEquals(2, server.requestCount());
			manager.close();
		}
	}

	// ------------------------------------------------------------------
	// R3：取消对队列中尚未开始的请求持续生效（doTranslate 不得把 cancelled 清掉）
	// ------------------------------------------------------------------

	@Test
	void cancelPersistsForQueuedRequestAndResetAllowsNewRun() throws Exception {
		CountDownLatch inFlight = new CountDownLatch(1);
		AtomicInteger calls = new AtomicInteger();
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) -> {
			int n = calls.incrementAndGet();
			if (n == 1) {
				inFlight.countDown();
				Thread.sleep(700); // 第一个请求在途，期间被 cancel
			}
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(translationsContent()));
		})) {
			server.setOnRequest(inFlight);
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 50),
					new TranslationCache(), null, Throttler.disabled());

			CompletableFuture<TranslationManager.TranslateResult> first = manager.translate(request());
			assertTrue(inFlight.await(10, TimeUnit.SECONDS));
			// 第二个请求已在 single-thread 队列里排队（尚未开始执行）
			CompletableFuture<TranslationManager.TranslateResult> queued = manager.translate(request());
			manager.cancel();

			TranslationManager.TranslateResult r1 = first.get(10, TimeUnit.SECONDS);
			TranslationManager.TranslateResult r2 = queued.get(10, TimeUnit.SECONDS);
			assertTrue(r1.cancelled(), "在途请求应被取消");
			assertTrue(r2.cancelled(), "队列中的后续请求必须同样被取消，而不是被 doTranslate 重置 cancelled 后继续跑");
			assertEquals(0, r2.translatedKeys());
			assertEquals(1, server.requestCount(), "取消后排队请求不得发起网络请求");
			assertTrue(manager.isCancelled(), "cancelled 标志应保持到显式 reset");

			// 显式 reset 后可以开始新一轮任务（模拟用户重新点击开始汉化）
			manager.reset();
			assertFalse(manager.isCancelled());
			TranslationManager.TranslateResult r3 = manager.translate(request()).get(20, TimeUnit.SECONDS);
			assertFalse(r3.cancelled());
			assertEquals(2, r3.translatedKeys(), "reset 后新任务应正常完成");
			manager.close();
		}
	}

	@Test
	void batchProgressCarriesNamespaceAndBatchTranslationsForPerBatchPersistence() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(0))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 1),
					new TranslationCache(), null, Throttler.disabled());
			java.util.List<TranslationManager.BatchProgress> events = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
			manager.setBatchProgressListener(p -> {
				if (!p.translations().isEmpty()) {
					events.add(p);
				}
			});
			manager.translate(new TranslationManager.TranslateRequest("modx", "ns_real", "zh_cn", threeEntries()))
					.get(30, TimeUnit.SECONDS);
			assertEquals(3, events.size(), "batchSize=1 → 每批一次带译文的进度回调");
			java.util.Map<String, String> merged = new LinkedHashMap<>();
			for (TranslationManager.BatchProgress p : events) {
				assertEquals("ns_real", p.namespace(), "进度必须带真实 namespace");
				assertEquals("modx", p.modId());
				assertEquals(3, p.batchCount());
				assertEquals(1, p.translations().size());
				merged.putAll(p.translations());
			}
			assertEquals("译:One", merged.get("k1"));
			assertEquals("译:Two", merged.get("k2"));
			assertEquals("译:Three", merged.get("k3"));
			manager.close();
		}
	}

	// ------------------------------------------------------------------
	// Phase 6b：429 限流恢复（首次 429 → 重试 200 成功，不丢已完成/已写入译文）
	// ------------------------------------------------------------------

	@Test
	void recoversFrom429RateLimitRetryAndKeepsCompletedTranslations(@TempDir Path dir) throws Exception {
		AtomicInteger calls = new AtomicInteger();
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) -> {
			if (calls.incrementAndGet() == 1) {
				return MockOpenAiServer.Response.error(429, "{\"error\":{\"message\":\"Rate limit reached\"}}");
			}
			JsonObject entries = extractEntries(b);
			JsonObject tr = new JsonObject();
			for (String k : entries.keySet()) {
				tr.addProperty(k, "译:" + entries.get(k).getAsString());
			}
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse(MockOpenAiServer.contentOf(tr)));
		})) {
			AiTranslationStore store = new AiTranslationStore(dir);
			store.mergeAndWrite("ns", Map.of("old", "旧译")); // 先有历史机译，验证限流重试不丢已写入内容
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 2, 1),
					new TranslationCache(), null, Throttler.disabled());
			manager.setBatchProgressListener(progress -> {
				if (!progress.translations().isEmpty()) {
					Map<String, String> hashes = new LinkedHashMap<>();
					for (String k : progress.translations().keySet()) {
						hashes.put(k, TranslationCache.sourceHash("k1".equals(k) ? "One" : "Two"));
					}
					try {
						store.mergeAndWrite(progress.namespace(), progress.translations(), hashes);
					} catch (Exception e) {
						throw new RuntimeException(e);
					}
				}
			});
			LinkedHashMap<String, String> input = new LinkedHashMap<>();
			input.put("k1", "One");
			input.put("k2", "Two");
			TranslationManager.TranslateResult r = manager.translate(
					new TranslationManager.TranslateRequest("modx", "ns", "zh_cn", input)).get(30, TimeUnit.SECONDS);
			assertTrue(r.errors().isEmpty(), r.errors().toString());
			assertEquals(2, r.translatedKeys());
			assertEquals(0, r.failedKeys());
			assertFalse(r.cancelled());
			assertEquals(3, server.requestCount(), "k1 首次 429 + 重试成功 + k2 正常 = 3 次请求");
			assertEquals(3, calls.get());

			// 429 后重试成功：两键译文都写入且历史旧键保留（不丢已完成/已写入）
			Map<String, String> ai = AiTranslationStore.readExisting(dir.resolve("ns").resolve(AiTranslationStore.AI_FILE));
			assertEquals("旧译", ai.get("old"), "已有历史机译不得因限流重试丢失");
			assertEquals("译:One", ai.get("k1"), "429 后重试成功的第一键应写入");
			assertEquals("译:Two", ai.get("k2"));
			assertEquals(3, ai.size());
			manager.close();
		}
	}

	// ------------------------------------------------------------------
	// 修复「翻译卡住」：整体超时（含慢 body）、超时拆半重试、取消立即返回、活动回调
	// ------------------------------------------------------------------

	@Test
	void slowBodyAfter200HeadersTimesOutOverallAndDoesNotHang() throws Exception {
		// 现场复现：200 响应头立刻返回，但 body 延迟 8s；timeout=1s、maxRetries=0。
		// 修复后应在约 1s（整体超时）内返回失败，而不是等 8s 甚至永久挂住。
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) ->
				MockOpenAiServer.Response.okSlowBody(MockOpenAiServer.chatResponse(translationsContent()), 8000L))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 1, 0, 50, 1),
					new TranslationCache(), null, Throttler.disabled());
			long start = System.nanoTime();
			TranslationManager.TranslateResult result = manager.translate(request()).get(15, TimeUnit.SECONDS);
			long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
			System.out.println("[timeout-evidence] manager slowBody timeout=1s bodyDelay=8000ms elapsedMs=" + elapsedMs
					+ " failedKeys=" + result.failedKeys() + " errors=" + result.errors());
			assertEquals(2, result.failedKeys(), "两键都应失败（超时）");
			assertEquals(0, result.translatedKeys());
			assertTrue(result.errors().stream().anyMatch(s -> s.contains("超时")), "errors=" + result.errors());
			assertTrue(elapsedMs < 4500L, "应在整体超时（约 1s）内返回，不能拖到 8s 的 body 写完，实际=" + elapsedMs + "ms");
			manager.close();
		}
	}

	@Test
	void timeoutOnMultiKeyBatchSplitsInHalfInsteadOfResendingWholeBatch() throws Exception {
		// 3 条一批、timeout=1s：第一次整批请求「卡在慢 body」→ 超时后不原样重发，而是拆成 2 + 1 两个子批；
		// 子批很快返回成功（mock：批次条数 > 1 时慢 body 4s，条数 == 1 时立即返回）。
		java.util.concurrent.atomic.AtomicInteger bigAttempts = new java.util.concurrent.atomic.AtomicInteger();
		java.util.concurrent.atomic.AtomicInteger smallRequests = new java.util.concurrent.atomic.AtomicInteger();
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) -> {
			JsonObject entries = extractEntries(b);
			JsonObject tr = new JsonObject();
			for (String k : entries.keySet()) {
				tr.addProperty(k, "译:" + entries.get(k).getAsString());
			}
			String resp = MockOpenAiServer.chatResponse(MockOpenAiServer.contentOf(tr));
			if (entries.size() >= 3) {
				bigAttempts.incrementAndGet();
				return MockOpenAiServer.Response.okSlowBody(resp, 4000L); // 3 条大 batch：头立刻回、body 4s 才写完 → 超过 1s 超时
			}
			smallRequests.incrementAndGet();
			return MockOpenAiServer.Response.ok(resp);
		})) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			// maxRetries=1（attempts=2），batchSize=50 → 3 键同属 1 批；超时后拆半（子批各带完整重试预算）
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 1, 1, 50, 1),
					new TranslationCache(), null, Throttler.disabled());
			long start = System.nanoTime();
			TranslationManager.TranslateResult result = manager.translate(
					new TranslationManager.TranslateRequest("splitmod", "splitmod", "zh_cn", threeEntries())).get(30, TimeUnit.SECONDS);
			long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
			System.out.println("[timeout-evidence] splitRetry bigAttempts=" + bigAttempts.get() + " smallRequests=" + smallRequests.get()
					+ " elapsedMs=" + elapsedMs + " translated=" + result.translatedKeys());
			assertEquals(1, bigAttempts.get(), "超时后不应把同一份 3 条大 batch 原样重发（只应发 1 次整批）");
			assertEquals(2, smallRequests.get(), "应拆成 2 条 + 1 条两个子批（各一次请求）");
			assertEquals(3, result.translatedKeys(), "子批全部成功，3 键都应译出");
			assertEquals(0, result.failedKeys());
			assertTrue(result.errors().isEmpty(), "errors=" + result.errors());
			assertEquals("译:One", result.translations().get("k1"));
			assertEquals("译:Two", result.translations().get("k2"));
			assertEquals("译:Three", result.translations().get("k3"));
			manager.close();
		}
	}

	@Test
	void cancelDuringSlowBodyReturnsImmediatelyFromManager() throws Exception {
		// 用户点取消：在途请求（慢 body、timeout=30s）必须立刻以 cancelled 结果返回，不等待超时
		CountDownLatch onReq = new CountDownLatch(1);
		try (MockOpenAiServer server = new MockOpenAiServer((p, m, b, a) ->
				MockOpenAiServer.Response.okSlowBody(MockOpenAiServer.chatResponse(translationsContent()), 9000L))) {
			server.setOnRequest(onReq);
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 50, 1),
					new TranslationCache(), null, Throttler.disabled());
			CompletableFuture<TranslationManager.TranslateResult> future = manager.translate(request());
			assertTrue(onReq.await(5, TimeUnit.SECONDS), "请求应已到达 mock 服务器");
			Thread.sleep(150);
			long start = System.nanoTime();
			manager.cancel();
			TranslationManager.TranslateResult result = future.get(3, TimeUnit.SECONDS);
			long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
			System.out.println("[timeout-evidence] cancelDuringSlowBody elapsedMs=" + elapsedMs + " cancelled=" + result.cancelled());
			assertTrue(result.cancelled(), "取消后应返回 cancelled 结果");
			assertTrue(elapsedMs < 2000L, "取消应在 2s 内返回（不等待 30s 超时或 9s body），实际=" + elapsedMs + "ms");
			manager.close();
		}
	}

	@Test
	void activityListenerReportsRequestStartAndCompletion() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer(echoTranslator(0))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 0, 1, 3),
					new TranslationCache(), null, Throttler.disabled());
			java.util.List<String> phases = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
			manager.setActivityListener(a -> phases.add(a.phase() + ":" + a.keys() + ":" + a.timeoutSeconds()));
			TranslationManager.TranslateResult result = manager.translate(
					new TranslationManager.TranslateRequest("actmod", "actmod", "zh_cn", threeEntries())).get(30, TimeUnit.SECONDS);
			assertEquals(3, result.translatedKeys());
			assertEquals(3, phases.stream().filter(p -> p.startsWith("request:1:30")).count(), "3 个单条批次各一次 request(timeout=30)");
			assertEquals(3, phases.stream().filter(p -> p.startsWith("done:1:30")).count(), "3 次 done");
			manager.close();
		}
	}
}
