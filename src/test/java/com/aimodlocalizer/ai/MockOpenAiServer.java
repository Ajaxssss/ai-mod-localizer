package com.aimodlocalizer.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地 mock OpenAI 兼容端点（测试用，JDK 内置 {@code com.sun.net.httpserver.HttpServer}）。
 * 由 {@link TranslationManagerTest} / {@link OpenAICompatibleProviderTest} 共用。
 */
final class MockOpenAiServer implements AutoCloseable {

	/** 每个请求的响应策略。 */
	@FunctionalInterface
	interface Responder {
		Response respond(String path, String method, String body, String authorization) throws Exception;
	}

	/**
	 * @param status       HTTP 状态码
	 * @param body         响应体
	 * @param bodyDelayMs  发出响应头之后、写响应体之前再等待的毫秒数（模拟「200 头已返回但模型还在生成 body」的慢响应）
	 */
	record Response(int status, String body, long bodyDelayMs) {
		Response(int status, String body) {
			this(status, body, 0L);
		}

		static Response ok(String body) {
			return new Response(200, body, 0L);
		}

		static Response okSlowBody(String body, long bodyDelayMs) {
			return new Response(200, body, Math.max(0L, bodyDelayMs));
		}

		static Response error(int status, String body) {
			return new Response(status, body, 0L);
		}
	}

	private final HttpServer server;
	private final Responder responder;
	private final AtomicInteger requestCount = new AtomicInteger();
	private final AtomicInteger inFlight = new AtomicInteger();
	private final AtomicInteger peakConcurrency = new AtomicInteger();
	private final java.util.concurrent.ExecutorService httpExecutor;
	private volatile String lastPath;
	private volatile String lastBody;
	private volatile String lastAuthorization;
	private volatile CountDownLatch onRequest;

	MockOpenAiServer(Responder responder) throws IOException {
		this.responder = responder;
		this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		// 多线程处理：HttpServer 默认单线程分发会人为串行化请求，无法测批次并发；改为缓存线程池
		this.httpExecutor = java.util.concurrent.Executors.newCachedThreadPool(r -> {
			Thread t = new Thread(r, "mock-openai-http");
			t.setDaemon(true);
			return t;
		});
		this.server.setExecutor(httpExecutor);
		this.server.createContext("/", this::handle);
		this.server.start();
	}

	/** 观察到的同时在途请求数峰值（验证批次并发是否真的并行发出）。 */
	int peakConcurrency() {
		return peakConcurrency.get();
	}

	/** 注册一个“请求到达”闩锁，供 cancel 测试等待请求真正进入服务器。 */
	void setOnRequest(CountDownLatch latch) {
		this.onRequest = latch;
	}

	String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	int requestCount() {
		return requestCount.get();
	}

	String lastPath() {
		return lastPath;
	}

	String lastBody() {
		return lastBody;
	}

	String lastAuthorization() {
		return lastAuthorization;
	}

	/** 构造一个标准 OpenAI Chat Completions 成功响应，其中 content 为翻译 JSON 文本。 */
	static String chatResponse(String content) {
		JsonObject message = new JsonObject();
		message.addProperty("content", content);
		JsonObject choice = new JsonObject();
		choice.add("message", message);
		JsonArray choices = new JsonArray();
		choices.add(choice);
		JsonObject root = new JsonObject();
		root.add("choices", choices);
		return new Gson().toJson(root);
	}

	/** 把翻译条目映射序列化为内嵌的 content 文本（供 mock 响应体使用）。 */
	static String contentOf(JsonObject translations) {
		return new Gson().toJson(translations);
	}

	@Override
	public void close() {
		server.stop(0);
		httpExecutor.shutdownNow();
	}

	private void handle(HttpExchange exchange) throws IOException {
		requestCount.incrementAndGet();
		int now = inFlight.incrementAndGet();
		peakConcurrency.accumulateAndGet(now, Math::max);
		try {
			handleInner(exchange);
		} finally {
			inFlight.decrementAndGet();
		}
	}

	private void handleInner(HttpExchange exchange) throws IOException {
		String path = exchange.getRequestURI().getPath();
		String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		String auth = exchange.getRequestHeaders().getFirst("Authorization");
		lastPath = path;
		lastBody = body;
		lastAuthorization = auth;
		if (onRequest != null) {
			onRequest.countDown();
		}
		Response response;
		try {
			response = responder.respond(path, exchange.getRequestMethod(), body, auth);
		} catch (Exception e) {
			response = Response.error(500, e.getMessage() == null ? "error" : e.getMessage());
		}
		try {
			byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			if (response.bodyDelayMs() > 0L) {
				// 「慢 body」模式：先发出 200 响应头（HttpRequest.timeout 到此已满足），再延迟才写响应体
				exchange.sendResponseHeaders(response.status(), bytes.length);
				try {
					Thread.sleep(response.bodyDelayMs());
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
				}
				try (OutputStream os = exchange.getResponseBody()) {
					os.write(bytes);
				}
			} else {
				exchange.sendResponseHeaders(response.status(), bytes.length);
				try (OutputStream os = exchange.getResponseBody()) {
					os.write(bytes);
				}
			}
		} catch (IOException e) {
			// 客户端已断开（例如被 cancel / 超时），忽略写失败
		}
	}
}
