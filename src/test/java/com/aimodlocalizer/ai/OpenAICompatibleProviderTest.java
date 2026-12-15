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
}
