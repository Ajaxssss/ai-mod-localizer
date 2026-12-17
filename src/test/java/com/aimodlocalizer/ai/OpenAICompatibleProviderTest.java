package com.aimodlocalizer.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link OpenAICompatibleProvider} 的请求构造 / 响应解析 / 错误处理测试（本地 mock 服务器）。 */
class OpenAICompatibleProviderTest {

	private static TranslateBatchRequest request(String url) {
		return new TranslateBatchRequest(
				Map.of("a", "Apple", "b", "Banana"),
				"zh_cn", "test-model", 0.3, 1024, Duration.ofSeconds(10));
	}

	@Test
	void buildsCorrectRequestUrlBodyAndAuth() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((path, method, body, auth) ->
				MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse("{\"a\":\"苹果\",\"b\":\"香蕉\"}")))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "sk-test-123");
			TranslateBatchResult result = provider.translateBatch(request(server.url())).get(10, TimeUnit.SECONDS);

			assertTrue(result.success());
			assertEquals("/chat/completions", server.lastPath());
			assertEquals("Bearer sk-test-123", server.lastAuthorization());

			JsonObject body = JsonParser.parseString(server.lastBody()).getAsJsonObject();
			assertEquals("test-model", body.get("model").getAsString());
			assertEquals(0.3, body.get("temperature").getAsDouble(), 1e-9);
			assertEquals(1024, body.get("max_tokens").getAsInt());
			JsonArray messages = body.getAsJsonArray("messages");
			assertEquals(2, messages.size());
			assertEquals("system", messages.get(0).getAsJsonObject().get("role").getAsString());
			assertEquals("user", messages.get(1).getAsJsonObject().get("role").getAsString());
			assertTrue(messages.get(1).getAsJsonObject().get("content").getAsString().contains("Apple"));
		}
	}

	@Test
	void parsesResponseContent() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((path, method, body, auth) ->
				MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse("{\"a\":\"苹果\"}")))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslateBatchResult result = provider.translateBatch(request(server.url())).get(10, TimeUnit.SECONDS);
			assertTrue(result.success());
			assertEquals("{\"a\":\"苹果\"}", result.content());
		}
	}

	@Test
	void httpErrorBecomesFailure() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((path, method, body, auth) ->
				MockOpenAiServer.Response.error(401, "{\"error\":\"bad key\"}"))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "sk-bad");
			TranslateBatchResult result = provider.translateBatch(request(server.url())).get(10, TimeUnit.SECONDS);
			assertFalse(result.success());
			assertTrue(result.error().contains("401"));
		}
	}

	@Test
	void missingChoicesBecomesFailure() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((path, method, body, auth) ->
				MockOpenAiServer.Response.ok("{\"choices\":[]}"))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslateBatchResult result = provider.translateBatch(request(server.url())).get(10, TimeUnit.SECONDS);
			assertFalse(result.success());
			assertTrue(result.error().contains("choices"));
		}
	}

	@Test
	void slowServerIsClassifiedAsTimeout() throws Exception {
		try (MockOpenAiServer server = new MockOpenAiServer((path, method, body, auth) -> {
			Thread.sleep(3000);
			return MockOpenAiServer.Response.ok(MockOpenAiServer.chatResponse("{\"a\":\"苹果\"}"));
		})) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslateBatchRequest shortTimeout = new TranslateBatchRequest(
					Map.of("a", "Apple"), "zh_cn", "test-model", 0.3, 1024, Duration.ofSeconds(1));
			TranslateBatchResult result = provider.translateBatch(shortTimeout).get(10, TimeUnit.SECONDS);
			assertFalse(result.success());
			assertTrue(result.timedOut(), "应把超时与普通失败区分开");
			assertTrue(result.error().contains("超时"));
		}
	}

	@Test
	void toStringRedactsApiKey() {
		OpenAICompatibleProvider provider = new OpenAICompatibleProvider("https://api.openai.com/v1", "sk-secret");
		assertFalse(provider.toString().contains("sk-secret"));
		assertTrue(provider.toString().contains("redacted"));
	}

	@Test
	void returnsFutureNotBlockingCall() {
		OpenAICompatibleProvider provider = new OpenAICompatibleProvider("http://127.0.0.1:1", "x");
		CompletableFuture<TranslateBatchResult> future = provider.translateBatch(request("http://127.0.0.1:1"));
		assertFalse(future.isDone());
	}

	// ------------------------------------------------------------------
	// 修复「翻译卡住」：整体超时（含响应体读取）+ 超时/取消真正中止底层 HTTP 交换
	// ------------------------------------------------------------------

	@Test
	void slowBodyAfter200HeadersIsStillTimedOutByOverallDeadline() throws Exception {
		// 复现现场：服务端立刻返回 200 响应头，但响应体（模型生成内容）延迟 6s 才写完。
		// JDK HttpRequest.timeout(1s) 只覆盖到「收到响应头」，所以必须靠 provider 的整体超时兜底：
		// 结果应为 timedOut=true，且耗时约 1s（远小于 body 的 6s），不拖到 body 完整返回。
		try (MockOpenAiServer server = new MockOpenAiServer((path, method, body, auth) ->
				MockOpenAiServer.Response.okSlowBody(MockOpenAiServer.chatResponse("{\"a\":\"苹果\"}"), 6000L))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslateBatchRequest shortTimeout = new TranslateBatchRequest(
					Map.of("a", "Apple"), "zh_cn", "test-model", 0.3, 1024, Duration.ofSeconds(1));
			long start = System.nanoTime();
			TranslateBatchResult result = provider.translateBatch(shortTimeout).get(10, TimeUnit.SECONDS);
			long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
			System.out.println("[timeout-evidence] slowBodyAfter200Headers timeout=1s bodyDelay=6000ms elapsedMs=" + elapsedMs
					+ " timedOut=" + result.timedOut());
			assertFalse(result.success());
			assertTrue(result.timedOut(), "200 头已到但 body 慢于 timeout 时也必须按超时返回: " + result);
			assertTrue(result.error().contains("超时"), result.error());
			assertTrue(elapsedMs < 4000L, "应按整体超时（约 1s）返回，不能等到 6s 的 body 写完，实际=" + elapsedMs + "ms");
			assertTrue(elapsedMs >= 800L, "不应早于 1s 超时阈值完成，实际=" + elapsedMs + "ms");
			assertEquals(1, server.requestCount());
		}
	}

	@Test
	void cancelDuringSlowBodyReturnsImmediately() throws Exception {
		// 用户点「取消」：future.cancel(true) 必须立刻返回，不能等到超时（此处 timeout=30s，body 延迟 8s）
		try (MockOpenAiServer server = new MockOpenAiServer((path, method, body, auth) ->
				MockOpenAiServer.Response.okSlowBody(MockOpenAiServer.chatResponse("{\"a\":\"苹果\"}"), 8000L))) {
			OpenAICompatibleProvider provider = new OpenAICompatibleProvider(server.url(), "");
			TranslateBatchRequest longTimeout = new TranslateBatchRequest(
					Map.of("a", "Apple"), "zh_cn", "test-model", 0.3, 1024, Duration.ofSeconds(30));
			CompletableFuture<TranslateBatchResult> future = provider.translateBatch(longTimeout);
			long deadline = System.nanoTime() + 5_000_000_000L;
			while (server.requestCount() < 1 && System.nanoTime() < deadline) {
				Thread.sleep(10L);
			}
			assertEquals(1, server.requestCount(), "请求应已到达 mock 服务器");
			long start = System.nanoTime();
			future.cancel(true);
			long cancelMs = (System.nanoTime() - start) / 1_000_000L;
			// 注：guarded 的上游 parsed 已完成时，cancel(true) 不会把 guarded 标记为 isCancelled，但其结果会被丢弃（语义同为取消）；
			// 无论哪种状态，future.get 都必须立刻抛 CancellationException（不等待 30s 超时）
			assertTrue(cancelMs < 500L, "cancel(true) 应立刻返回，实际=" + cancelMs + "ms");
			boolean threw = false;
			try {
				future.get(2, TimeUnit.SECONDS);
			} catch (java.util.concurrent.CancellationException e) {
				threw = true;
			}
			assertTrue(threw, "已取消的 future.get 应立即抛 CancellationException（不等待 30s 超时）；isCancelled="
					+ future.isCancelled() + ", isDone=" + future.isDone());
		}
	}
}
