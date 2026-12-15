package com.aimodlocalizer.scanner;

import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanIssue;
import com.aimodlocalizer.scanner.model.ScanResult;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 扫描日志输出器：把 {@link ScanResult} 按统一格式写入 {@link AiModLocalizer#LOGGER}（SLF4J）。
 *
 * <pre>
 * [AI Mod Localizer] scan summary | mods=55 (types={builtin=2, fabric=53}, origins={PATH=54, NESTED=1}) withLanguage=3 namespaces=4 enKeys=N translated=M untranslated=K coverage=xx.xx% issues=I duration=NNms
 * [AI Mod Localizer] scan mod | &lt;id&gt; &lt;version&gt; | &lt;name&gt; | type=&lt;..&gt; env=&lt;..&gt; origin=&lt;..&gt; parent=&lt;..|–&gt; | roots=&lt;根路径逗号连接&gt; | namespaces=&lt;n&gt; en=&lt;e&gt; translated=&lt;t&gt; untranslated=&lt;u&gt; coverage=&lt;xx.xx%|N/A&gt; status=&lt;..&gt;
 * [AI Mod Localizer] scan namespace | &lt;modId&gt; :: &lt;ns&gt; | en=&lt;e&gt; translated=&lt;t&gt; missing=&lt;m&gt; empty=&lt;e&gt; sameAsEnglish=&lt;s&gt; extraChinese=&lt;x&gt; coverage=&lt;..&gt; status=&lt;..&gt;
 * [AI Mod Localizer] scan issue | mod=&lt;modId&gt; ns=&lt;ns|–&gt; path=&lt;path|–&gt; | &lt;message&gt;
 * </pre>
 *
 * 覆盖率统一格式化为 {@code xx.xx%}（{@link Locale#ROOT}）；当 en 键数为 0（覆盖率不适用）时显示 {@code N/A}。
 */
public final class ScanLogger {

	private ScanLogger() {
	}

	/** 把扫描结果完整打印到 Mod 日志器。result 为 null 时只打一条告警，不抛异常。 */
	public static void log(ScanResult result) {
		if (result == null) {
			AiModLocalizer.LOGGER.warn("[AI Mod Localizer] scan summary | skipped: scan result is null");
			return;
		}

		Map<String, Integer> types = new TreeMap<>();
		Map<String, Integer> origins = new TreeMap<>();
		for (ModInfo mod : result.mods()) {
			types.merge(groupKey(mod.metadataType()), 1, Integer::sum);
			origins.merge(groupKey(mod.originKind()), 1, Integer::sum);
		}

		AiModLocalizer.LOGGER.info(
				"[AI Mod Localizer] scan summary | mods={} (types={}, origins={}) withLanguage={} namespaces={} enKeys={} translated={} untranslated={} coverage={} issues={} duration={}ms",
				result.modCount(), types, origins, result.modsWithLanguage(), result.namespaceCount(),
				result.totalEnglishKeys(), result.totalTranslatedKeys(), result.totalUntranslatedKeys(),
				formatCoverage(result.totalEnglishKeys(), result.overallCoverage()),
				result.allIssues().size(), result.durationMillis());

		for (ModInfo mod : result.mods()) {
			AiModLocalizer.LOGGER.info(
					"[AI Mod Localizer] scan mod | {} {} | {} | type={} env={} origin={} parent={} | roots={} | namespaces={} en={} translated={} untranslated={} coverage={} status={}",
					mod.id(), orDash(mod.version()), mod.name(), orDash(mod.metadataType()), orDash(mod.environment()),
					orDash(mod.originKind()), orDash(mod.containingModId()), rootsText(mod.rootPaths()),
					mod.namespaces().size(), mod.englishKeyCount(), mod.translatedKeyCount(), mod.untranslatedKeyCount(),
					formatCoverage(mod.englishKeyCount(), mod.coverage()), mod.status());

			for (NamespaceInfo ns : mod.namespaces()) {
				AiModLocalizer.LOGGER.info(
						"[AI Mod Localizer] scan namespace | {} :: {} | en={} translated={} missing={} empty={} sameAsEnglish={} extraChinese={} coverage={} status={}",
						mod.id(), ns.namespace(), ns.englishKeyCount(), ns.translatedKeyCount(), ns.missingKeyCount(),
						ns.emptyKeyCount(), ns.sameAsEnglishKeyCount(), ns.extraChineseKeyCount(),
						formatCoverage(ns.englishKeyCount(), ns.coverage()), ns.status());
			}
		}

		for (ScanIssue issue : result.allIssues()) {
			AiModLocalizer.LOGGER.warn("[AI Mod Localizer] scan issue | mod={} ns={} path={} | {}",
					orDash(issue.modId()), orDash(issue.namespace()), orDash(issue.path()), oneLine(issue.message()));
		}
	}

	/**
	 * 覆盖率展示：en 键数为 0（不适用）→ {@code N/A}；否则 {@code xx.xx%}（Locale.ROOT）。
	 */
	static String formatCoverage(int englishKeyCount, double coverage) {
		if (englishKeyCount <= 0) {
			return "N/A";
		}
		return String.format(Locale.ROOT, "%.2f%%", coverage * 100.0);
	}

	private static String groupKey(String value) {
		return value == null || value.isBlank() ? "unknown" : value;
	}

	private static String orDash(String value) {
		return value == null || value.isEmpty() ? "-" : value;
	}

	private static String rootsText(List<String> rootPaths) {
		return rootPaths == null || rootPaths.isEmpty() ? "-" : String.join(",", rootPaths);
	}

	private static String oneLine(String message) {
		return message == null ? "" : message.replaceAll("\\s+", " ").trim();
	}
}
