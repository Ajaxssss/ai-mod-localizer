package com.aimodlocalizer.ai;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * OpenAI 兼容 Chat Completions 协议的完整实现（Phase 3 首个可用 provider）。
 *
 * <ul>
 *   <li>端点：{@code POST {baseUrl}/chat/completions}；</li>
 *   <li>请求体：{@code model}、{@code messages}（system + user）、{@code temperature}、{@code max_tokens}；</li>
 *   <li>鉴权：{@code Authorization: Bearer <apiKey>}（apiKey 为空时不带该头，便于本地 mock 测试）；</li>
 *   <li>响应解析：取 {@code choices[0].message.content}，作为<b>原始文本</b>返回，交由
 *       {@link TranslationValidator} 解析校验；</li>
 *   <li>HTTP 走 JDK {@code java.net.http.HttpClient} 的异步 API，超时来自请求参数，可被
 *       {@link CompletableFuture#cancel(boolean)} 取消。</li>
 * </ul>
 *
 * <p>安全：{@code apiKey} 只出现在出站请求头里，绝不打印、绝不落日志；{@link #toString()} 已脱敏。</p>
 */
public final class OpenAICompatibleProvider implements AIProvider {

	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	private final String baseUrl;
	private final String apiKey;
	private final HttpClient httpClient;

	/**
	 * @param baseUrl 兼容端点根地址（末尾斜杠会被去掉），例如 {@code https://api.openai.com/v1}
	 * @param apiKey  API 密钥；可为空串（本地 mock / 测试场景）
	 */
	public OpenAICompatibleProvider(String baseUrl, String apiKey) {
		this.baseUrl = normalizeBaseUrl(baseUrl);
		this.apiKey = apiKey == null ? "" : apiKey;
		this.httpClient = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(30))
				.build();
	}

	@Override
	public CompletableFuture<TranslateBatchResult> translateBatch(TranslateBatchRequest request) {
		final HttpRequest httpRequest;
		try {
			httpRequest = buildRequest(request);
		} catch (RuntimeException e) {
			return CompletableFuture.completedFuture(TranslateBatchResult.failure("构建请求失败: " + describe(e)));
		}
		return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
				.handle(this::toResult);
	}

	private TranslateBatchResult toResult(HttpResponse<String> response, Throwable error) {
		if (error != null) {
			Throwable cause = unwrap(error);
			if (cause instanceof java.net.http.HttpTimeoutException) {
				// 超时单独分类，使 TranslationManager 的超时分支可达且可区分于普通网络失败
				return TranslateBatchResult.timeout("请求超时: " + describe(cause));
			}
			return TranslateBatchResult.failure("请求失败: " + describe(cause));
		}
		int status = response.statusCode();
		String body = response.body();
		if (status < 200 || status >= 300) {
			return TranslateBatchResult.failure("HTTP " + status + ": " + truncate(body));
		}
		try {
			JsonElement root = JsonParser.parseString(body == null ? "" : body);
			if (root == null || !root.isJsonObject()) {
				return TranslateBatchResult.failure("响应不是 JSON 对象");
			}
			JsonObject object = root.getAsJsonObject();
			JsonElement choices = object.get("choices");
			if (choices == null || !choices.isJsonArray() || choices.getAsJsonArray().isEmpty()) {
				return TranslateBatchResult.failure("响应缺少 choices");
			}
			JsonObject first = choices.getAsJsonArray().get(0).getAsJsonObject();
			JsonElement message = first.get("message");
			if (message == null || !message.isJsonObject()) {
				return TranslateBatchResult.failure("响应缺少 choices[0].message");
			}
			JsonElement content = message.getAsJsonObject().get("content");
			if (content == null || !content.isJsonPrimitive() || !content.getAsJsonPrimitive().isString()) {
				return TranslateBatchResult.failure("响应缺少 choices[0].message.content 或类型非字符串");
			}
			return TranslateBatchResult.ok(content.getAsString());
		} catch (RuntimeException e) {
			return TranslateBatchResult.failure("解析响应失败: " + describe(e));
		}
	}

	HttpRequest buildRequest(TranslateBatchRequest request) {
		URI uri = URI.create(baseUrl + "/chat/completions");
		JsonObject body = new JsonObject();
		body.addProperty("model", request.model() == null ? "" : request.model());
		JsonArray messages = new JsonArray();
		JsonObject system = new JsonObject();
		system.addProperty("role", "system");
		system.addProperty("content", PromptRules.SYSTEM_PROMPT);
		messages.add(system);
		JsonObject user = new JsonObject();
		user.addProperty("role", "user");
		user.addProperty("content", PromptRules.buildUserPrompt(request.entries(), request.targetLang()));
		messages.add(user);
		body.add("messages", messages);
		body.addProperty("temperature", request.temperature());
		body.addProperty("max_tokens", request.maxTokens());

		HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
				.header("Content-Type", "application/json")
				.timeout(request.timeout())
				.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)));
		if (!apiKey.isEmpty()) {
			builder.header("Authorization", "Bearer " + apiKey);
		}
		return builder.build();
	}

	private static Throwable unwrap(Throwable t) {
		Throwable cur = t;
		while ((cur instanceof CompletionException) && cur.getCause() != null) {
			cur = cur.getCause();
		}
		return cur;
	}

	private static String normalizeBaseUrl(String baseUrl) {
		if (baseUrl == null) {
			return "";
		}
		String trimmed = baseUrl.trim();
		while (trimmed.endsWith("/")) {
			trimmed = trimmed.substring(0, trimmed.length() - 1);
		}
		return trimmed;
	}

	private static String truncate(String s) {
		if (s == null) {
			return "";
		}
		String compact = s.replaceAll("\\s+", " ").trim();
		return compact.length() > 300 ? compact.substring(0, 300) + "…" : compact;
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		return text.length() > 300 ? text.substring(0, 300) + "…" : text;
	}

	@Override
	public String toString() {
		return "OpenAICompatibleProvider{baseUrl=" + baseUrl + ", apiKey=" + (apiKey.isEmpty() ? "<empty>" : "<redacted>") + "}";
	}
}
