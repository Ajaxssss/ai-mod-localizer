package com.aimodlocalizer.ai;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 3c 端到端验收：用项目真实代码（{@link OpenAICompatibleProvider} + {@link TranslationManager}）
 * 连真实 DeepSeek，证明程序路径与 curl 冒烟一致地兼容 DeepSeek 的 OpenAI 兼容协议。
 *
 * <p><b>默认被禁用</b>：仅当环境变量 {@code AIML_DEEPSEEK_API_KEY} 存在且非空时启用；
 * 普通 {@code ./gradlew test} 不依赖 key、不因缺 key 失败。</p>
 *
 * <p>运行命令（项目根目录，Git Bash，需 JDK 25）：</p>
 * <pre>
 * export JAVA_HOME="C:/Users/Alfh/AppData/Roaming/.minecraft/runtime/java-runtime-epsilon"
 * export AIML_DEEPSEEK_API_KEY="&lt;你的 DeepSeek key&gt;"
 * ./gradlew test --tests "com.aimodlocalizer.ai.DeepSeekE2ETest"
 * </pre>
 *
 * <p>安全：key 只从环境变量读取，绝不写死；baseUrl/model 不含任何凭据。</p>
 */
@EnabledIfEnvironmentVariable(named = "AIML_DEEPSEEK_API_KEY", matches = ".+")
class DeepSeekE2ETest {

	private static final String BASE_URL = "https://api.deepseek.com";
	private static final String MODEL = "deepseek-chat";

	/**
	 * 输入覆盖规格要求的全部保留物：{@code %s}（无索引）、{@code %1$s}（有索引）、
	 * {@code %d}（与 {@code %s} 组成无索引顺序校验）、{@code §x} hex 格式码、{@code \n} 换行。
	 */
	private static Map<String, String> entries() {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		m.put("e2e.greeting", "Hello %s, %1$s again");
		m.put("e2e.combat", "Kill %s with %d damage");
		m.put("e2e.colored", "§x§R§R§G§G§B§BColored name");
		m.put("e2e.multiline", "Line one\nLine two");
		return m;
	}

	@Test
	void translatesViaDeepSeekEndToEnd() throws Exception {
		String apiKey = System.getenv("AIML_DEEPSEEK_API_KEY");
		assertNotNull(apiKey, "AIML_DEEPSEEK_API_KEY 不能为 null");

		AIConfig config = AIConfig.defaults(AIProviderType.OPENAI, BASE_URL, apiKey, MODEL);
		OpenAICompatibleProvider provider = new OpenAICompatibleProvider(BASE_URL, apiKey);
		TranslationManager manager = new TranslationManager(provider, config, new TranslationCache());

		Map<String, String> input = entries();
		TranslationManager.TranslateRequest request =
				new TranslationManager.TranslateRequest("e2e", "e2e", "zh_cn", input);

		// 第一次：真实 HTTP 往返（success=true 由 manager 仅在 provider 成功且校验通过时计 translatedKeys 来体现）
		TranslationManager.TranslateResult first = manager.translate(request).get(200, TimeUnit.SECONDS);
		assertFalse(first.cancelled());
		assertTrue(first.errors().isEmpty(), "errors=" + first.errors());
		assertEquals(input.size(), first.translatedKeys(), "result=" + first);
		assertEquals(0, first.failedKeys(), "result=" + first);
		assertEquals(0, first.cachedKeys());

		Map<String, String> translations = first.translations();

		// ③ key 集合完全一致（无缺失/多余）
		assertEquals(new TreeSet<>(input.keySet()), new TreeSet<>(translations.keySet()));

		// ② 中文输出：译文非空且与英文源不同
		for (Map.Entry<String, String> e : input.entrySet()) {
			String zh = translations.get(e.getKey());
			assertNotNull(zh, "缺失译文 key=" + e.getKey());
			assertFalse(zh.isBlank(), "译文为空 key=" + e.getKey());
			assertNotEquals(e.getValue(), zh, "译文与英文源相同 key=" + e.getKey());
		}

		// ④ 复用 TranslationValidator：占位符/格式码/换行校验（无索引顺序一致、有索引可重排、数量一致）
		String finalContent = new Gson().toJson(translations);
		TranslationValidator.ValidationResult validation = TranslationValidator.validate(input, finalContent);
		assertTrue(validation.valid(), "占位符/格式码/换行校验未通过: " + validation.issues());

		// ⑤ 缓存命中：同一批再译一次，应全部走缓存（cachedKeys==全部）、不发起新 HTTP（translatedKeys==0）
		TranslationManager.TranslateResult second = manager.translate(request).get(200, TimeUnit.SECONDS);
		assertEquals(input.size(), second.cachedKeys(), "第二次应全部命中缓存: " + second);
		assertEquals(0, second.translatedKeys(), "第二次不应发起新翻译: " + second);
		assertEquals(0, second.failedKeys(), "result=" + second);
		assertEquals(translations, second.translations());

		manager.close();
	}
}
