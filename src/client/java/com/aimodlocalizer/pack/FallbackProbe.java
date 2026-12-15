package com.aimodlocalizer.pack;

import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.client.AiModLocalizerClient;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.LanguageManager;
import net.minecraft.locale.Language;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 回退验证探针（验收用，运行时证据）：资源包重载完成后，从 Phase 1 的扫描结果里挑一个
 * <b>普通 Mod</b>（排除 {@code metadataType=builtin} 的内置 Mod，如 {@code minecraft}/{@code java}）的
 * 「有 en_us、但 zh_cn 缺失」的命名空间，再挑一个<b>本次发布未包含</b>的键，用 Minecraft 语言 API
 * 查询其当前解析值并与英文原值比对，打印一行 INFO 日志：
 *
 * <pre>
 * [AI Mod Localizer] pack fallback probe | lang=&lt;当前选中语言代码&gt; ns=&lt;ns&gt; key=&lt;key&gt; resolved="..." equalsEnglish=true/false
 * </pre>
 *
 * 期望结果：{@code lang=zh_cn} 下该键未经翻译 → 游戏回退到 en_us 的值 → {@code equalsEnglish=true}；
 * 这同时证明当前语言确实是 zh_cn、外部资源包已生效且未译键正确回退英文。
 * 找不到合适候选时打印一行 INFO 说明（不静默）：{@code pack fallback probe | skipped reason=<原因> lang=<当前语言>}。
 * 探针自身任何异常都被捕获并记 error，不影响游戏。
 */
public final class FallbackProbe {

	private FallbackProbe() {
	}

	private record Candidate(String namespace, String key, String englishValue) {
	}

	/**
	 * 执行探针并打印日志。必须在资源重载完成之后调用（通常在渲染线程上）。
	 *
	 * @param packDir 本次发布的资源包目录（用于读取已发布的键集合，优先选择未被本次发布的键）；可为 null
	 */
	public static void probeAndLog(Path packDir) {
		try {
			String lang = currentLanguage();
			ScanResult scan = AiModLocalizerClient.getLastScanResult();
			if (scan == null) {
				AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack fallback probe | skipped reason=no-scan-result lang={}", lang);
				return;
			}
			Map<String, Set<String>> publishedKeys = readPublishedKeys(packDir);

			Candidate chosen = null;
			outer:
			for (ModInfo mod : scan.mods()) {
				if (isBuiltin(mod)) {
					continue; // 排除内置 Mod（minecraft / java 等）：只从普通 Mod 里挑候选
				}
				for (NamespaceInfo ns : mod.namespaces()) {
					if (!ns.hasEnglishFile() || ns.hasChineseFile() || ns.englishKeyCount() <= 0) {
						continue; // 只选「有 en_us 但 zh_cn 缺失」的命名空间
					}
					Set<String> published = publishedKeys.getOrDefault(ns.namespace(), Set.of());
					for (LanguageEntry entry : ns.entries()) {
						if (entry.englishValue() == null || entry.englishValue().isBlank()) {
							continue;
						}
						if (published.contains(entry.key())) {
							continue; // 优先取本次发布未包含的键
						}
						chosen = new Candidate(ns.namespace(), entry.key(), entry.englishValue());
						break outer;
					}
				}
			}

			if (chosen == null) {
				AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack fallback probe | skipped reason=no-eligible-namespace lang={}", lang);
				return;
			}

			Language language = Language.getInstance();
			String resolved = language == null ? null : language.getOrDefault(chosen.key());
			boolean equalsEnglish = chosen.englishValue().equals(resolved);
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack fallback probe | lang={} ns={} key={} resolved=\"{}\" equalsEnglish={}",
					lang, chosen.namespace(), chosen.key(), escapeForLog(resolved), equalsEnglish);
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack fallback probe failed", t);
		}
	}

	/** 是否为内置 Mod（metadataType 为 builtin，例如 minecraft / java）。 */
	private static boolean isBuiltin(ModInfo mod) {
		String type = mod.metadataType();
		return type != null && "builtin".equalsIgnoreCase(type.trim());
	}

	/** 当前选中的语言代码（例如 {@code zh_cn}）；取不到时返回 {@code unknown}。 */
	private static String currentLanguage() {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null) {
				LanguageManager manager = mc.getLanguageManager();
				if (manager != null) {
					String selected = manager.getSelected();
					if (selected != null && !selected.isBlank()) {
						return selected;
					}
				}
			}
		} catch (Throwable ignored) {
			// 取不到当前语言不影响探针整体，回退为 unknown
		}
		return "unknown";
	}

	/** 读取本次生成的资源包中各 namespace 的 zh_cn 键集合（用于避开已发布键）；失败按空处理。 */
	private static Map<String, Set<String>> readPublishedKeys(Path packDir) {
		Map<String, Set<String>> result = new HashMap<>();
		if (packDir == null) {
			return result;
		}
		try {
			Path assets = packDir.resolve("assets");
			if (!Files.isDirectory(assets)) {
				return result;
			}
			try (DirectoryStream<Path> stream = Files.newDirectoryStream(assets)) {
				for (Path nsDir : stream) {
					try {
						if (!Files.isDirectory(nsDir) || nsDir.getFileName() == null) {
							continue;
						}
						Path langFile = nsDir.resolve("lang").resolve("zh_cn.json");
						if (!Files.isRegularFile(langFile)) {
							continue;
						}
						JsonElement root = JsonParser.parseString(Files.readString(langFile, StandardCharsets.UTF_8));
						if (root == null || !root.isJsonObject()) {
							continue;
						}
						Set<String> keys = new HashSet<>();
						for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
							keys.add(entry.getKey());
						}
						result.put(nsDir.getFileName().toString(), keys);
					} catch (Exception ignored) {
						// 单个 namespace 读取失败不影响探针
					}
				}
			}
		} catch (Exception ignored) {
			// 读取失败时退化为“没有已发布键”的选择方式
		}
		return result;
	}

	private static String escapeForLog(String value) {
		if (value == null) {
			return "";
		}
		return value.replace("\\", "\\\\").replace("\"", "\\\"").replaceAll("[\\r\\n]+", " ");
	}
}
