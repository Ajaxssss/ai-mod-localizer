package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInput;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanIssue;
import com.aimodlocalizer.scanner.model.TranslationStatus;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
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
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 语言文件提取器：只读地扫描一个 Mod 的若干资源根路径，找出其中所有
 * {@code assets/<namespace>/lang/en_us.json} 与 {@code assets/<namespace>/lang/zh_cn.json}，
 * 解析并扁平化后交给 {@link TranslationCoverage} 统计，产出 {@link NamespaceInfo} 列表与 {@link ScanIssue} 列表。
 *
 * <h2>设计要点</h2>
 * <ul>
 *   <li><b>路径形态</b>：开发环境的根是目录；生产单 jar / 嵌套 jar 的根是 Fabric Loader 提供的 ZipFileSystem 根 Path。
 *       本类只通过 {@code Files.*} / {@code DirectoryStream} 只读访问，<b>绝不自己打开 jar、也绝不关闭 root 所在的 FileSystem</b>，
 *       并且不写任何文件、不修改原 jar。</li>
 *   <li><b>多根合并</b>：同一 Mod 的多个 root 依次扫描；同一命名空间的同一个文件（en_us / zh_cn 各自独立）以<b>先出现者为准</b>，
 *       例如 en_us 来自 root A、zh_cn 来自 root B 时会正常合并。</li>
 *   <li><b>失败隔离</b>：逐 root、逐命名空间、逐文件 try/catch；IO 异常、非法 JSON、JSON 顶层不是对象、非 UTF-8 文本等
 *       都会记一条 {@link ScanIssue} 并跳过该文件（该命名空间仍尽量产出，例如缺英文时状态为 {@link TranslationStatus#NO_ENGLISH}）；
 *       除 Error 外绝不向外抛异常。</li>
 *   <li><b>JSON 规则</b>：使用 Gson；嵌套对象递归扁平化为 {@code a.b.c}；叶子值必须是字符串，非字符串叶子（数字/布尔/数组/null）忽略并记 issue；
 *       空文件、纯空白、{@code {}} 均视为 0 个键（不记 issue）；重复键按 Gson 默认行为后者覆盖前者。</li>
 * </ul>
 */
public class LanguageExtractor {

	public static final String ASSETS_DIR = "assets";
	public static final String LANG_DIR = "lang";
	public static final String EN_US_FILE = "en_us.json";
	public static final String ZH_CN_FILE = "zh_cn.json";

	/** 提取结果：按命名空间名升序的统计 + 非致命 issues。 */
	public record ExtractionResult(List<NamespaceInfo> namespaces, List<ScanIssue> issues) {
		public ExtractionResult {
			namespaces = namespaces == null ? List.of() : List.copyOf(namespaces);
			issues = issues == null ? List.of() : List.copyOf(issues);
		}
	}

	/** 使用 {@link ModInput} 的 id 与 rootPaths 进行提取。 */
	public ExtractionResult extract(ModInput input) {
		if (input == null) {
			return new ExtractionResult(List.of(), List.of());
		}
		return extract(input.id(), input.rootPaths());
	}

	/**
	 * 扫描给定根路径列表，提取所有命名空间的翻译统计。
	 *
	 * @param modId 所属 Mod id（写入 issues）
	 * @param roots 资源根路径（目录或 ZipFileSystem 根 Path）；null / 空列表返回空结果
	 * @return 命名空间统计（按 namespace 升序）与 issues
	 */
	public ExtractionResult extract(String modId, List<Path> roots) {
		String ownerId = modId == null ? "" : modId;
		if (roots == null || roots.isEmpty()) {
			return new ExtractionResult(List.of(), List.of());
		}
		List<ScanIssue> issues = new ArrayList<>();
		// TreeMap 保证命名空间按名称升序输出
		Map<String, NamespaceData> namespaces = new TreeMap<>();
		for (Path root : roots) {
			if (root == null) {
				continue;
			}
			try {
				scanRoot(ownerId, root, namespaces, issues);
			} catch (Exception e) {
				issues.add(new ScanIssue(ownerId, null, display(root), "无法读取根路径: " + describe(e)));
			}
		}
		List<NamespaceInfo> result = new ArrayList<>(namespaces.size());
		for (NamespaceData data : namespaces.values()) {
			try {
				result.add(data.toNamespaceInfo());
			} catch (Exception e) {
				issues.add(new ScanIssue(ownerId, data.namespace, null, "汇总命名空间统计失败: " + describe(e)));
			}
		}
		return new ExtractionResult(result, issues);
	}

	// ------------------------------------------------------------------
	// 根路径 / 命名空间发现
	// ------------------------------------------------------------------

	private void scanRoot(String modId, Path root, Map<String, NamespaceData> namespaces, List<ScanIssue> issues) {
		String rootDisplay = display(root);
		boolean exists;
		try {
			exists = Files.exists(root);
		} catch (Exception e) {
			issues.add(new ScanIssue(modId, null, rootDisplay, "无法访问根路径: " + describe(e)));
			return;
		}
		if (!exists) {
			issues.add(new ScanIssue(modId, null, rootDisplay, "根路径不存在，已跳过: " + rootDisplay));
			return;
		}
		boolean directory;
		try {
			directory = Files.isDirectory(root);
		} catch (Exception e) {
			issues.add(new ScanIssue(modId, null, rootDisplay, "无法判断根路径类型: " + describe(e)));
			return;
		}
		if (!directory) {
			issues.add(new ScanIssue(modId, null, rootDisplay, "根路径不是目录（无法作为资源目录读取）: " + rootDisplay));
			return;
		}

		Path assets = root.resolve(ASSETS_DIR);
		boolean hasAssets;
		try {
			hasAssets = Files.isDirectory(assets);
		} catch (Exception e) {
			issues.add(new ScanIssue(modId, null, ASSETS_DIR, "无法访问 assets 目录: " + describe(e)));
			return;
		}
		if (!hasAssets) {
			return; // 没有 assets 目录（例如纯代码模块 / java / fabricloader），正常情况，不记 issue
		}

		// 先收集并排序命名空间名，避免依赖 DirectoryStream 的不确定顺序
		TreeSet<String> namespaceNames = new TreeSet<>();
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(assets)) {
			for (Path child : stream) {
				try {
					if (Files.isDirectory(child) && child.getFileName() != null) {
						namespaceNames.add(child.getFileName().toString());
					}
				} catch (Exception e) {
					issues.add(new ScanIssue(modId, null, ASSETS_DIR, "读取 assets 子项失败: " + describe(e)));
				}
			}
		} catch (Exception e) {
			issues.add(new ScanIssue(modId, null, ASSETS_DIR, "无法列出 assets 目录: " + describe(e)));
			return;
		}

		for (String namespace : namespaceNames) {
			try {
				scanNamespace(modId, namespace, root, namespaces, issues);
			} catch (Exception e) {
				issues.add(new ScanIssue(modId, namespace, ASSETS_DIR + "/" + namespace + "/" + LANG_DIR, "扫描命名空间失败: " + describe(e)));
			}
		}
	}

	private void scanNamespace(String modId, String namespace, Path root, Map<String, NamespaceData> namespaces, List<ScanIssue> issues) {
		Path langDir = root.resolve(ASSETS_DIR).resolve(namespace).resolve(LANG_DIR);
		if (!Files.isDirectory(langDir)) {
			return; // 例如只有贴图/音效的命名空间，不算语言命名空间
		}
		String enRelative = ASSETS_DIR + "/" + namespace + "/" + LANG_DIR + "/" + EN_US_FILE;
		String zhRelative = ASSETS_DIR + "/" + namespace + "/" + LANG_DIR + "/" + ZH_CN_FILE;
		Path enPath = langDir.resolve(EN_US_FILE);
		Path zhPath = langDir.resolve(ZH_CN_FILE);

		boolean enExists = isRegularFile(modId, namespace, enPath, enRelative, issues);
		boolean zhExists = isRegularFile(modId, namespace, zhPath, zhRelative, issues);
		if (!enExists && !zhExists) {
			return;
		}

		NamespaceData data = namespaces.computeIfAbsent(namespace, NamespaceData::new);

		// 同名文件以先扫描到的 root 为准（first wins）；两个文件各自独立判定
		if (enExists && !data.englishProcessed) {
			data.englishProcessed = true;
			data.hasEnglishFile = true;
			data.english = readLangFile(modId, namespace, enPath, enRelative, issues);
		}
		if (zhExists && !data.chineseProcessed) {
			data.chineseProcessed = true;
			data.hasChineseFile = true;
			data.chinese = readLangFile(modId, namespace, zhPath, zhRelative, issues);
		}
	}

	private static boolean isRegularFile(String modId, String namespace, Path file, String relativePath, List<ScanIssue> issues) {
		try {
			return Files.isRegularFile(file);
		} catch (Exception e) {
			issues.add(new ScanIssue(modId, namespace, relativePath, "无法检查语言文件: " + describe(e)));
			return false;
		}
	}

	// ------------------------------------------------------------------
	// 单个语言文件的读取、解码、解析与扁平化
	// ------------------------------------------------------------------

	/**
	 * 读取并解析一个语言文件。任何失败都会记录 issue 并返回空映射（不抛出）。
	 *
	 * @return 扁平化后的 to key → value（保持插入顺序；解析顺序与文件 JSON 顺序一致）
	 */
	private static Map<String, String> readLangFile(String modId, String namespace, Path file, String relativePath, List<ScanIssue> issues) {
		byte[] bytes;
		try {
			bytes = Files.readAllBytes(file);
		} catch (Exception e) {
			issues.add(new ScanIssue(modId, namespace, relativePath, "读取语言文件失败: " + describe(e)));
			return Map.of();
		}

		String text;
		try {
			text = decodeUtf8Strict(bytes);
		} catch (CharacterCodingException e) {
			issues.add(new ScanIssue(modId, namespace, relativePath, "语言文件不是合法的 UTF-8 文本: " + describe(e)));
			return Map.of();
		}

		// 容忍 UTF-8 BOM
		if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
			text = text.substring(1);
		}
		if (text.trim().isEmpty()) {
			return Map.of(); // 空文件视为 0 个键
		}

		JsonElement parsed;
		try {
			parsed = JsonParser.parseString(text);
		} catch (RuntimeException e) {
			issues.add(new ScanIssue(modId, namespace, relativePath, "JSON 解析失败: " + describe(e)));
			return Map.of();
		}
		if (parsed == null || !parsed.isJsonObject()) {
			issues.add(new ScanIssue(modId, namespace, relativePath, "语言文件顶层不是 JSON 对象"));
			return Map.of();
		}

		Map<String, String> flattened = new LinkedHashMap<>();
		try {
			flattenObject(modId, namespace, relativePath, parsed.getAsJsonObject(), "", flattened, issues);
		} catch (RuntimeException e) {
			// 理论上不会发生；保底：保留已扁平化的部分并记录 issue
			issues.add(new ScanIssue(modId, namespace, relativePath, "扁平化语言文件失败: " + describe(e)));
		}
		return flattened;
	}

	private static String decodeUtf8Strict(byte[] bytes) throws CharacterCodingException {
		CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT);
		return decoder.decode(ByteBuffer.wrap(bytes)).toString();
	}

	/**
	 * 递归扁平化 JSON 对象：嵌套对象 {@code {"a":{"b":"x"}}} → 键 {@code a.b}；
	 * 叶子必须是字符串，否则忽略并记录 issue（key 级）。
	 */
	private static void flattenObject(String modId, String namespace, String relativePath, JsonObject object, String prefix,
			Map<String, String> out, List<ScanIssue> issues) {
		for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
			String key = entry.getKey();
			String fullKey = prefix.isEmpty() ? key : prefix + "." + key;
			JsonElement value = entry.getValue();

			if (value == null || value.isJsonNull()) {
				addNonStringIssue(modId, namespace, relativePath, fullKey, "NULL", issues);
			} else if (value.isJsonObject()) {
				flattenObject(modId, namespace, relativePath, value.getAsJsonObject(), fullKey, out, issues);
			} else if (value.isJsonArray()) {
				addNonStringIssue(modId, namespace, relativePath, fullKey, "ARRAY", issues);
			} else if (value.isJsonPrimitive()) {
				JsonPrimitive primitive = value.getAsJsonPrimitive();
				if (primitive.isString()) {
					out.put(fullKey, primitive.getAsString());
				} else if (primitive.isNumber()) {
					addNonStringIssue(modId, namespace, relativePath, fullKey, "NUMBER", issues);
				} else if (primitive.isBoolean()) {
					addNonStringIssue(modId, namespace, relativePath, fullKey, "BOOLEAN", issues);
				} else {
					addNonStringIssue(modId, namespace, relativePath, fullKey, "PRIMITIVE", issues);
				}
			} else {
				addNonStringIssue(modId, namespace, relativePath, fullKey, "UNKNOWN", issues);
			}
		}
	}

	private static void addNonStringIssue(String modId, String namespace, String relativePath, String key, String type, List<ScanIssue> issues) {
		issues.add(new ScanIssue(modId, namespace, relativePath, "忽略非字符串的翻译值: key=" + key + " (类型: " + type + ")"));
	}

	// ------------------------------------------------------------------
	// 辅助
	// ------------------------------------------------------------------

	private static String display(Path path) {
		return ScanEngine.displayRoot(path);
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		return text.length() > 300 ? text.substring(0, 300) + "…" : text;
	}

	/** 单个命名空间在两个 root 间累积的数据。 */
	private static final class NamespaceData {
		final String namespace;
		boolean englishProcessed;
		boolean chineseProcessed;
		boolean hasEnglishFile;
		boolean hasChineseFile;
		Map<String, String> english = Map.of();
		Map<String, String> chinese = Map.of();

		NamespaceData(String namespace) {
			this.namespace = namespace;
		}

		NamespaceInfo toNamespaceInfo() {
			TranslationCoverage.Coverage coverage = TranslationCoverage.compute(english, chinese);
			TranslationStatus status = (!hasEnglishFile && !hasChineseFile)
					? TranslationStatus.NO_LANGUAGE_FILES
					: coverage.status();
			List<LanguageEntry> entries = coverage.entries();
			return new NamespaceInfo(
					namespace,
					entries,
					hasEnglishFile,
					hasChineseFile,
					coverage.englishKeyCount(),
					coverage.translatedKeyCount(),
					coverage.untranslatedKeyCount(),
					coverage.missingKeyCount(),
					coverage.emptyKeyCount(),
					coverage.sameAsEnglishKeyCount(),
					coverage.extraChineseKeyCount(),
					coverage.coverage(),
					status);
		}
	}
}
