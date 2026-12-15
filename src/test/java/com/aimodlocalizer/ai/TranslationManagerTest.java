package com.aimodlocalizer.ai;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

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
			TranslationManager manager = new TranslationManager(provider, config(server.url(), 30, 1, 1),
					new TranslationCache(), (completed, total, failed) -> lastCompleted.set(completed), Throttler.disabled());
			TranslationManager.TranslateResult result = manager.translate(request()).get(30, TimeUnit.SECONDS);
			assertEquals(2, result.translatedKeys());
			assertEquals(2, lastCompleted.get());
			manager.close();
		}
	}
}
