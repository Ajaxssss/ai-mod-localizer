package com.aimodlocalizer.ai;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 翻译结果校验器（纯函数，可单测）。
 *
 * <p>职责：把模型返回的原始文本解析成 {@code key -> 译文} 映射，并做<b>硬校验</b>：</p>
 * <ul>
 *   <li>文本必须是合法 JSON 对象（可容忍 markdown 围栏 {@code ```json ... ```}），值必须全是字符串；</li>
 *   <li>key 集合与输入<b>完全一致</b>（无缺失、无多余）；</li>
 *   <li>每个 key 的占位符（{@code %s}/{@code %1$s}/{@code %d}/...）、格式码（{@code §x}）、换行符数量
 *       与原文一致：<b>无索引占位符</b>（{@code %s}/{@code %d}/{@code %f} 等）按出现<b>顺序</b>逐一比对；
 *       <b>有索引占位符</b>（{@code %1$s}/{@code %2$d} 等）可重排、按多重集合比对；格式码按多重集合、
 *       换行按数量比对。</li>
 * </ul>
 *
 * <p>校验是<b>全批成功/全批失败</b>语义：任何一个 key 不合规则整批 {@code valid=false}，由
 * {@link TranslationManager} 触发重试；连续失败后记失败、绝不覆盖既有官方/人工译文。</p>
 */
public final class TranslationValidator {

	/** 占位符：{@code %} + 可选 {@code 12$} + 转换字符（s/d/f/...）；{@code %%} 也视为占位符需保持。 */
	private static final Pattern PLACEHOLDER = Pattern.compile("%(?:\\d+\\$)?[a-zA-Z%]");

	/** 有索引占位符：{@code %N$X}（如 {@code %1$s}/{@code %2$d}），本身表达参数顺序，允许译文重排。 */
	private static final Pattern INDEXED_PLACEHOLDER = Pattern.compile("%\\d+\\$[a-zA-Z]");

	/** 无索引占位符：{@code %X}（如 {@code %s}/{@code %d}/{@code %f}），顺序敏感，必须与原文顺序一致。 */
	private static final Pattern UNINDEXED_PLACEHOLDER = Pattern.compile("%[a-zA-Z]");

	/** Minecraft 格式码：{@code §} + [0-9a-f]（颜色）/ k l m n o（样式）/ r（重置）/ x（hex 前缀）。 */
	private static final Pattern FORMAT_CODE = Pattern.compile("§[0-9a-fklmnorx]", Pattern.CASE_INSENSITIVE);

	private TranslationValidator() {
	}

	/** 校验结果。 */
	public record ValidationResult(boolean valid, Map<String, String> translations, List<String> issues) {

		public static ValidationResult ok(Map<String, String> translations) {
			return new ValidationResult(true, translations, List.of());
		}

		public static ValidationResult invalid(List<String> issues) {
			return new ValidationResult(false, Map.of(), issues == null ? List.of() : List.copyOf(issues));
		}
	}

	/**
	 * 校验模型返回的原始文本。
	 *
	 * @param input  期望的输入条目（key -> 英文原文）
	 * @param content 模型返回的原始内容（可能含 markdown 围栏）
	 * @return 校验结果；{@code valid == true} 时 {@code translations} 为解析出的 {@code key -> 中文译文}
	 */
	public static ValidationResult validate(Map<String, String> input, String content) {
		Map<String, String> parsed;
		try {
			parsed = parseTranslationJson(content);
		} catch (RuntimeException e) {
			return ValidationResult.invalid(List.of("JSON 解析失败: " + e.getMessage()));
		}
		if (parsed == null) {
			return ValidationResult.invalid(List.of("未找到 JSON 对象"));
		}

		List<String> issues = new ArrayList<>();
		Map<String, String> expected = input == null ? Map.of() : input;

		// key 集合完全一致
		Map<String, String> expectedCopy = new HashMap<>(expected);
		for (Map.Entry<String, String> entry : parsed.entrySet()) {
			if (!expectedCopy.containsKey(entry.getKey())) {
				issues.add("多余 key: " + entry.getKey());
			}
		}
		for (String key : expectedCopy.keySet()) {
			if (!parsed.containsKey(key)) {
				issues.add("缺失 key: " + key);
			}
		}

		// 逐 key 比对占位符/格式码/换行
		for (Map.Entry<String, String> entry : expected.entrySet()) {
			String key = entry.getKey();
			String source = entry.getValue() == null ? "" : entry.getValue();
			String translated = parsed.get(key);
			if (translated == null) {
				continue; // 缺失已在上一步记录
			}
			if (!placeholdersConsistent(source, translated)) {
				issues.add("占位符不一致（无索引占位符须顺序一致、有索引占位符可重排）: key=" + key
						+ " 原文=" + placeholders(source) + " 译文=" + placeholders(translated));
			}
			if (!multisetEquals(formatCodes(source), formatCodes(translated))) {
				issues.add("格式码不一致: key=" + key + " 原文=" + formatCodes(source) + " 译文=" + formatCodes(translated));
			}
			if (newlineCount(source) != newlineCount(translated)) {
				issues.add("换行符数量不一致: key=" + key + " 原文=" + newlineCount(source) + " 译文=" + newlineCount(translated));
			}
		}

		if (!issues.isEmpty()) {
			return ValidationResult.invalid(issues);
		}
		return ValidationResult.ok(parsed);
	}

	/**
	 * 把模型返回的原始文本解析成 {@code key -> 译文} 映射。
	 *
	 * <ul>
	 *   <li>容忍 markdown 围栏（{@code ```json ... ```} 或 {@code ``` ... ```}）；</li>
	 *   <li>取第一个 {@code { ... }} 平衡段；</li>
	 *   <li>顶层必须是 JSON 对象且所有值必须是字符串，否则抛 {@link IllegalArgumentException}。</li>
	 * </ul>
	 *
	 * @param content 模型返回的原始内容
	 * @return 解析出的扁平映射（保持 JSON 内顺序）
	 * @throws IllegalArgumentException 内容为 null/空白、找不到 JSON、顶层不是对象、含非字符串值
	 */
	public static Map<String, String> parseTranslationJson(String content) {
		if (content == null || content.isBlank()) {
			throw new IllegalArgumentException("内容为空");
		}
		String json = extractJsonObject(content);
		JsonElement root;
		try {
			root = JsonParser.parseString(json);
		} catch (RuntimeException e) {
			throw new IllegalArgumentException("非法 JSON: " + e.getMessage());
		}
		if (root == null || !root.isJsonObject()) {
			throw new IllegalArgumentException("顶层不是 JSON 对象");
		}
		JsonObject object = root.getAsJsonObject();
		Map<String, String> result = new LinkedHashMap<>();
		for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
			JsonElement value = entry.getValue();
			if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
				throw new IllegalArgumentException("存在非字符串值: key=" + entry.getKey());
			}
			result.put(entry.getKey(), value.getAsString());
		}
		return result;
	}

	/** 提取第一个平衡的 {@code { ... }} JSON 对象文本（先剥掉可能的 markdown 围栏）。 */
	private static String extractJsonObject(String content) {
		String text = content.trim();
		// 剥掉 ```json / ``` 围栏
		if (text.startsWith("```")) {
			int firstNewline = text.indexOf('\n');
			if (firstNewline >= 0) {
				text = text.substring(firstNewline + 1);
			}
			int fenceEnd = text.lastIndexOf("```");
			if (fenceEnd >= 0) {
				text = text.substring(0, fenceEnd);
			}
		}
		int start = text.indexOf('{');
		int end = text.lastIndexOf('}');
		if (start < 0 || end <= start) {
			throw new IllegalArgumentException("未找到 JSON 对象");
		}
		return text.substring(start, end + 1);
	}

	/** 提取占位符 token 列表（保持出现顺序）。 */
	private static List<String> placeholders(String s) {
		List<String> result = new ArrayList<>();
		Matcher m = PLACEHOLDER.matcher(s == null ? "" : s);
		while (m.find()) {
			result.add(m.group());
		}
		return result;
	}

	/**
	 * 占位符一致性：无索引占位符（{@code %s}/{@code %d}/...）按出现顺序逐一比对；
	 * 有索引占位符（{@code %1$s}/...）按多重集合比对（允许译文重排）；{@code %%} 按数量比对。
	 */
	private static boolean placeholdersConsistent(String source, String translated) {
		List<String> src = placeholders(source);
		List<String> tgt = placeholders(translated);
		List<String> srcIndexed = new ArrayList<>();
		List<String> tgtIndexed = new ArrayList<>();
		List<String> srcUnindexed = new ArrayList<>();
		List<String> tgtUnindexed = new ArrayList<>();
		int srcPercent = 0;
		int tgtPercent = 0;
		for (String token : src) {
			classify(token, srcIndexed, srcUnindexed);
			if ("%%".equals(token)) {
				srcPercent++;
			}
		}
		for (String token : tgt) {
			classify(token, tgtIndexed, tgtUnindexed);
			if ("%%".equals(token)) {
				tgtPercent++;
			}
		}
		boolean indexedOk = multisetEquals(srcIndexed, tgtIndexed);
		boolean unindexedOk = srcUnindexed.equals(tgtUnindexed); // 顺序敏感
		boolean percentOk = srcPercent == tgtPercent;
		return indexedOk && unindexedOk && percentOk;
	}

	private static void classify(String token, List<String> indexed, List<String> unindexed) {
		if (INDEXED_PLACEHOLDER.matcher(token).matches()) {
			indexed.add(token);
		} else if (UNINDEXED_PLACEHOLDER.matcher(token).matches()) {
			unindexed.add(token);
		}
		// 其余（%%）不计入 indexed/unindexed，由调用方单独按数量比对
	}

	/** 提取格式码 token 列表（保持出现顺序）。 */
	private static List<String> formatCodes(String s) {
		List<String> result = new ArrayList<>();
		Matcher m = FORMAT_CODE.matcher(s == null ? "" : s);
		while (m.find()) {
			result.add(m.group());
		}
		return result;
	}

	/** 换行计数：实际换行符 {@code \n} 与转义序列 {@code \\n}（反斜杠+n 两字符）都各算一个。 */
	private static int newlineCount(String s) {
		if (s == null) {
			return 0;
		}
		int count = 0;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '\n') {
				count++;
			} else if (c == '\\' && i + 1 < s.length() && s.charAt(i + 1) == 'n') {
				count++;
				i++;
			}
		}
		return count;
	}

	private static boolean multisetEquals(List<String> a, List<String> b) {
		Map<String, Integer> ca = toCounts(a);
		Map<String, Integer> cb = toCounts(b);
		return ca.equals(cb);
	}

	private static Map<String, Integer> toCounts(List<String> tokens) {
		Map<String, Integer> counts = new HashMap<>();
		for (String token : tokens) {
			counts.merge(token, 1, Integer::sum);
		}
		return counts;
	}
}
