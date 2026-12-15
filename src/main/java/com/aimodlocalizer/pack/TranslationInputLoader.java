package com.aimodlocalizer.pack;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 翻译输入加载器：读取 {@code translationsDir/<namespace>/} 下的
 * {@code zh_cn.json}（人工译文，最高优先）与可选的 {@code zh_cn.ai.json}（机器/AI 译文，低优先）。
 *
 * <ul>
 *   <li>输入约定为<b>扁平 JSON 对象</b>：{@code {"translation.key": "译文"}}；值必须是字符串；</li>
 *   <li>目录名（namespace）必须匹配 {@code [a-z0-9_.-]+} 且不含 {@code ..}，非法目录名记 issue 并跳过；</li>
 *   <li>文件不存在不是错误；文件为空/仅空白、非法 JSON、顶层不是对象、非 UTF-8 → 记 issue 并跳过该文件；</li>
 *   <li>非字符串值（数字/布尔/对象/数组/null）→ 记 issue 并跳过该条目，其余条目继续读取；</li>
 *   <li>本类只读、不抛异常（除 Error 外），失败都进 {@link LoadResult#issues()}。</li>
 * </ul>
 */
public final class TranslationInputLoader {

	public static final String HUMAN_FILE = "zh_cn.json";
	public static final String GENERATED_FILE = "zh_cn.ai.json";

	/** 加载结果：按 namespace 升序的输入 + 非致命问题列表（人类可读字符串）。 */
	public record LoadResult(List<NamespaceTranslations> namespaces, List<String> issues) {
		public LoadResult {
			namespaces = namespaces == null ? List.of() : List.copyOf(namespaces);
			issues = issues == null ? List.of() : List.copyOf(issues);
		}
	}

	/**
	 * 读取翻译输入目录。
	 *
	 * @param translationsDir 形如 {@code <gameDir>/config/ai_mod_localizer/translations} 的目录；
	 *                        null / 不存在 / 不是目录 → 返回空结果且无 issue
	 * @return 加载结果（namespace 按名称升序）
	 */
	public LoadResult load(Path translationsDir) {
		List<NamespaceTranslations> result = new ArrayList<>();
		List<String> issues = new ArrayList<>();
		if (translationsDir == null) {
			return new LoadResult(List.of(), List.of());
		}
		boolean isDir;
		try {
			isDir = Files.isDirectory(translationsDir);
		} catch (Exception e) {
			issues.add("无法访问翻译输入目录: " + translationsDir + " (" + describe(e) + ")");
			return new LoadResult(List.of(), issues);
		}
		if (!isDir) {
			return new LoadResult(List.of(), List.of());
		}

		TreeSet<String> namespaceDirs = new TreeSet<>();
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(translationsDir)) {
			for (Path child : stream) {
				try {
					if (Files.isDirectory(child) && child.getFileName() != null) {
						namespaceDirs.add(child.getFileName().toString());
					}
				} catch (Exception e) {
					issues.add("无法检查翻译输入子项: " + describe(e));
				}
			}
		} catch (Exception e) {
			issues.add("无法列出翻译输入目录: " + translationsDir + " (" + describe(e) + ")");
			return new LoadResult(List.of(), issues);
		}

		for (String namespace : namespaceDirs) {
			if (!NamespaceTranslations.isValidNamespace(namespace)) {
				issues.add("非法 namespace 目录名，已跳过: " + namespace + "（要求匹配 [a-z0-9_.-]+ 且不含 ..）");
				continue;
			}
			try {
				Path nsDir = translationsDir.resolve(namespace);
				Map<String, String> human = readFile(namespace, HUMAN_FILE, nsDir.resolve(HUMAN_FILE), issues);
				Map<String, String> generated = readFile(namespace, GENERATED_FILE, nsDir.resolve(GENERATED_FILE), issues);
				if (human.isEmpty() && generated.isEmpty()) {
					continue;
				}
				result.add(new NamespaceTranslations(namespace, human, generated));
			} catch (Exception e) {
				issues.add("读取命名空间输入失败，已跳过: " + namespace + " (" + describe(e) + ")");
			}
		}
		return new LoadResult(result, issues);
	}

	/**
	 * 读取单个翻译 JSON 文件；不存在返回空映射且不记 issue；任何解析问题记 issue 并返回空映射（不抛）。
	 */
	private static Map<String, String> readFile(String namespace, String fileName, Path file, List<String> issues) {
		String label = namespace + "/" + fileName;
		boolean exists;
		try {
			exists = Files.isRegularFile(file);
		} catch (Exception e) {
			issues.add(label + ": 无法检查文件 (" + describe(e) + ")");
			return Map.of();
		}
		if (!exists) {
			return Map.of();
		}

		String text;
		try {
			byte[] bytes = Files.readAllBytes(file);
			text = decodeUtf8Strict(bytes);
		} catch (CharacterCodingException e) {
			issues.add(label + ": 文件不是合法的 UTF-8 文本 (" + describe(e) + ")");
			return Map.of();
		} catch (Exception e) {
			issues.add(label + ": 读取文件失败 (" + describe(e) + ")");
			return Map.of();
		}

		if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
			text = text.substring(1); // 容忍 UTF-8 BOM
		}
		if (text.trim().isEmpty()) {
			issues.add(label + ": 文件为空或仅空白，已忽略");
			return Map.of();
		}

		JsonElement root;
		try {
			root = JsonParser.parseString(text);
		} catch (RuntimeException e) {
			issues.add(label + ": JSON 解析失败 (" + describe(e) + ")");
			return Map.of();
		}
		if (root == null || !root.isJsonObject()) {
			issues.add(label + ": JSON 顶层不是对象（输入应为扁平 {key: value} 对象）");
			return Map.of();
		}

		Map<String, String> entries = new LinkedHashMap<>();
		JsonObject object = root.getAsJsonObject();
		for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
			String key = entry.getKey();
			JsonElement value = entry.getValue();
			if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
				JsonPrimitive primitive = value.getAsJsonPrimitive();
				entries.put(key, primitive.getAsString());
			} else {
				issues.add(label + ": 忽略非字符串值 key=" + key + " (类型: " + jsonType(value) + ")");
			}
		}
		return entries;
	}

	private static String jsonType(JsonElement value) {
		if (value == null || value.isJsonNull()) {
			return "NULL";
		}
		if (value.isJsonObject()) {
			return "OBJECT";
		}
		if (value.isJsonArray()) {
			return "ARRAY";
		}
		if (value.isJsonPrimitive()) {
			JsonPrimitive p = value.getAsJsonPrimitive();
			if (p.isNumber()) {
				return "NUMBER";
			}
			if (p.isBoolean()) {
				return "BOOLEAN";
			}
			return p.isString() ? "STRING" : "PRIMITIVE";
		}
		return "UNKNOWN";
	}

	private static String decodeUtf8Strict(byte[] bytes) throws CharacterCodingException {
		CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT);
		return decoder.decode(ByteBuffer.wrap(bytes)).toString();
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		return text.length() > 300 ? text.substring(0, 300) + "…" : text;
	}
}
