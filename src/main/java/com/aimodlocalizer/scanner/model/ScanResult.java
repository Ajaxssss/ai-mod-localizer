package com.aimodlocalizer.scanner.model;

import java.util.List;
import java.util.Objects;

/**
 * 一次完整扫描的统一结果（不可变快照，供日志、后续 GUI 与测试使用）。
 *
 * @param mods                   所有 Mod 的扫描结果，按 id 升序
 * @param modCount               Mod 总数（= mods.size()）
 * @param modsWithLanguage       至少拥有一个语言命名空间（有 en_us 或 zh_cn 文件）的 Mod 数量
 * @param namespaceCount         所有 Mod 的命名空间总数
 * @param totalEnglishKeys       所有 Mod 的 en_us 键总数（总分母）
 * @param totalTranslatedKeys    所有 Mod 的已翻译键总数
 * @param totalUntranslatedKeys  所有 Mod 的未翻译键总数（= totalEnglishKeys - totalTranslatedKeys）
 * @param overallCoverage        总覆盖率（0.0 ~ 1.0）；totalEnglishKeys == 0 时为 0.0
 * @param allIssues              所有 Mod 的 issues 汇总（按 mods 顺序）
 * @param durationMillis         本次扫描耗时（毫秒）
 */
public record ScanResult(
		List<ModInfo> mods,
		int modCount,
		int modsWithLanguage,
		int namespaceCount,
		int totalEnglishKeys,
		int totalTranslatedKeys,
		int totalUntranslatedKeys,
		double overallCoverage,
		List<ScanIssue> allIssues,
		long durationMillis) {

	public ScanResult {
		mods = mods == null ? List.of() : List.copyOf(mods);
		Objects.requireNonNull(allIssues, "allIssues");
		allIssues = List.copyOf(allIssues);
	}

	/** 空结果（没有任何 Mod 数据，仅携带 issues 与耗时）；用于极端失败时的保底返回。 */
	public static ScanResult empty(long durationMillis, List<ScanIssue> issues) {
		return new ScanResult(List.of(), 0, 0, 0, 0, 0, 0, 0.0, issues == null ? List.of() : issues, Math.max(0L, durationMillis));
	}
}
