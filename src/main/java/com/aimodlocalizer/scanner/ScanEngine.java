package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ModInput;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanIssue;
import com.aimodlocalizer.scanner.model.ScanResult;
import com.aimodlocalizer.scanner.model.TranslationStatus;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 扫描引擎（纯 Java 内核入口）：对一组 {@link ModInput} 逐个提取翻译统计，并汇总成统一的 {@link ScanResult}。
 *
 * <ul>
 *   <li><b>单 Mod 失败隔离</b>：每个 Mod 单独 try/catch（{@code Exception}）；某个 Mod 抛出未预期异常时，
 *       只把它记为失败（空 namespaces、{@link TranslationStatus#NO_LANGUAGE_FILES}、带一条 issue），继续扫描其余 Mod；</li>
 *   <li><b>排序</b>：Fabric Loader 在开发环境下返回的 Mod 顺序不稳定，因此输出统一按 Mod id 升序排列；</li>
 *   <li><b>汇总</b>：对全部 ModInfo 求和得到总数、命名空间数、总覆盖率、issues 汇总与耗时；</li>
 *   <li>本类不打印日志（结果由 client 侧的 {@code ScanLogger} 输出），便于单测。</li>
 * </ul>
 */
public final class ScanEngine {

	private final LanguageExtractor extractor;

	public ScanEngine() {
		this(new LanguageExtractor());
	}

	public ScanEngine(LanguageExtractor extractor) {
		this.extractor = Objects.requireNonNull(extractor, "extractor");
	}

	/**
	 * 扫描给定的 Mod 列表。
	 *
	 * @param inputs 扫描输入（null 或空 → 空结果）；列表中的 null 元素会被忽略
	 * @return 统一扫描结果（mods 按 id 升序）
	 */
	public ScanResult scan(List<ModInput> inputs) {
		long startNanos = System.nanoTime();
		List<ModInfo> mods = new ArrayList<>();
		if (inputs != null) {
			for (ModInput input : inputs) {
				if (input == null) {
					continue;
				}
				mods.add(scanOne(input));
			}
		}
		mods.sort(Comparator.comparing(ModInfo::id));

		int modCount = mods.size();
		int modsWithLanguage = 0;
		int namespaceCount = 0;
		int totalEnglish = 0;
		int totalTranslated = 0;
		int totalUntranslated = 0;
		List<ScanIssue> allIssues = new ArrayList<>();
		for (ModInfo mod : mods) {
			if (!mod.namespaces().isEmpty()) {
				modsWithLanguage++;
			}
			namespaceCount += mod.namespaces().size();
			totalEnglish += mod.englishKeyCount();
			totalTranslated += mod.translatedKeyCount();
			totalUntranslated += mod.untranslatedKeyCount();
			allIssues.addAll(mod.issues());
		}
		double overallCoverage = totalEnglish == 0 ? 0.0 : totalTranslated / (double) totalEnglish;
		long durationMillis = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
		return new ScanResult(List.copyOf(mods), modCount, modsWithLanguage, namespaceCount, totalEnglish, totalTranslated,
				totalUntranslated, overallCoverage, List.copyOf(allIssues), durationMillis);
	}

	/** 扫描单个 Mod；任何 Exception 都被隔离为本 Mod 的失败结果。 */
	private ModInfo scanOne(ModInput input) {
		List<String> rootDisplays = new ArrayList<>();
		for (Path root : input.rootPaths()) {
			if (root != null) {
				rootDisplays.add(displayRoot(root));
			}
		}
		try {
			LanguageExtractor.ExtractionResult extracted = extractor.extract(input);
			if (extracted == null) {
				ScanIssue issue = new ScanIssue(input.id(), null, null, "语言提取器返回了 null 结果");
				return buildModInfo(input, rootDisplays, List.of(), List.of(issue));
			}
			return buildModInfo(input, rootDisplays, extracted.namespaces(), extracted.issues());
		} catch (Exception e) {
			ScanIssue issue = new ScanIssue(input.id(), null, null, "扫描 Mod 时发生未预期异常: " + describe(e));
			return buildModInfo(input, rootDisplays, List.of(), List.of(issue));
		}
	}

	/**
	 * 按 javadoc 规则聚合 Mod 级状态。
	 *
	 * <ol>
	 *   <li>无 namespace → NO_LANGUAGE_FILES；</li>
	 *   <li>全部 COMPLETE → COMPLETE；</li>
	 *   <li>全部无可用英文（全部为 NO_ENGLISH / NO_LANGUAGE_FILES）→ NO_ENGLISH；</li>
	 *   <li>translated 总数 == 0 → UNTRANSLATED；</li>
	 *   <li>否则 → PARTIAL。</li>
	 * </ol>
	 */
	public static TranslationStatus aggregateStatus(List<NamespaceInfo> namespaces) {
		if (namespaces == null || namespaces.isEmpty()) {
			return TranslationStatus.NO_LANGUAGE_FILES;
		}
		boolean allComplete = true;
		boolean allWithoutEnglish = true;
		int translated = 0;
		for (NamespaceInfo ns : namespaces) {
			TranslationStatus status = ns.status();
			if (status != TranslationStatus.COMPLETE) {
				allComplete = false;
			}
			if (status != TranslationStatus.NO_ENGLISH && status != TranslationStatus.NO_LANGUAGE_FILES) {
				allWithoutEnglish = false;
			}
			translated += ns.translatedKeyCount();
		}
		if (allComplete) {
			return TranslationStatus.COMPLETE;
		}
		if (allWithoutEnglish) {
			return TranslationStatus.NO_ENGLISH;
		}
		if (translated == 0) {
			return TranslationStatus.UNTRANSLATED;
		}
		return TranslationStatus.PARTIAL;
	}

	private static ModInfo buildModInfo(ModInput input, List<String> rootDisplays, List<NamespaceInfo> namespaces, List<ScanIssue> issues) {
		List<NamespaceInfo> namespaceList = namespaces == null ? List.of() : List.copyOf(namespaces);
		List<ScanIssue> issueList = issues == null ? List.of() : List.copyOf(issues);
		int english = 0;
		int translated = 0;
		for (NamespaceInfo ns : namespaceList) {
			english += ns.englishKeyCount();
			translated += ns.translatedKeyCount();
		}
		int untranslated = english - translated;
		double coverage = english == 0 ? 0.0 : translated / (double) english;
		TranslationStatus status = aggregateStatus(namespaceList);
		return new ModInfo(
				input.id(),
				input.name(),
				input.version(),
				input.metadataType(),
				input.environment(),
				input.description(),
				input.license(),
				input.authors(),
				input.iconPath(),
				input.originKind(),
				input.containingModId(),
				List.copyOf(rootDisplays),
				namespaceList,
				english,
				translated,
				untranslated,
				coverage,
				status,
				issueList);
	}

	/**
	 * 根路径的展示字符串：默认文件系统（目录）用 {@code path.toString()}，ZipFileSystem（jar/嵌套 jar）用 {@code path.toUri().toString()}。
	 */
	public static String displayRoot(Path path) {
		if (path == null) {
			return "";
		}
		try {
			if (path.getFileSystem() == FileSystems.getDefault()) {
				return path.toString();
			}
			return path.toUri().toString();
		} catch (Exception e) {
			return String.valueOf(path);
		}
	}

	private static String describe(Throwable t) {
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		return text.length() > 300 ? text.substring(0, 300) + "…" : text;
	}
}
