package com.aimodlocalizer.scanner.model;

import java.util.List;
import java.util.Objects;

/**
 * 单个 Mod 的扫描结果（元数据 + 各命名空间统计 + Mod 级聚合 + 该 Mod 的 issues）。
 *
 * <h2>Mod 级聚合规则（对 {@code namespaces} 求和）</h2>
 * <ul>
 *   <li>{@code englishKeyCount} = Σ {@link NamespaceInfo#englishKeyCount()}；</li>
 *   <li>{@code translatedKeyCount} = Σ {@link NamespaceInfo#translatedKeyCount()}；</li>
 *   <li>{@code untranslatedKeyCount = englishKeyCount - translatedKeyCount}；</li>
 *   <li>{@code coverage = englishKeyCount == 0 ? 0.0 : translatedKeyCount / (double) englishKeyCount}。</li>
 * </ul>
 *
 * <h2>Mod 级状态聚合规则</h2>
 * <ol>
 *   <li>没有任何命名空间（无语言文件）→ {@link TranslationStatus#NO_LANGUAGE_FILES}；</li>
 *   <li>所有命名空间都是 {@link TranslationStatus#COMPLETE} → {@link TranslationStatus#COMPLETE}；</li>
 *   <li>所有命名空间都没有可用英文（状态全为 {@code NO_ENGLISH} / {@code NO_LANGUAGE_FILES}）→ {@link TranslationStatus#NO_ENGLISH}；</li>
 *   <li>否则若 {@code translatedKeyCount == 0} → {@link TranslationStatus#UNTRANSLATED}；</li>
 *   <li>其余情况 → {@link TranslationStatus#PARTIAL}。</li>
 * </ol>
 *
 * @param id                   Mod id
 * @param name                 Mod 显示名
 * @param version              版本
 * @param metadataType         元数据类型
 * @param environment          环境
 * @param description          描述
 * @param license              许可证
 * @param authors              作者列表
 * @param iconPath             图标路径（可空）
 * @param originKind           来源类型：{@code PATH} / {@code NESTED} / {@code UNKNOWN}
 * @param containingModId      嵌套 jar 子 Mod 的父 Mod id（非嵌套为 {@code null}）
 * @param rootPaths            展示用根路径字符串：默认文件系统用 {@code path.toString()}，ZipFileSystem 用 {@code path.toUri().toString()}
 * @param namespaces           命名空间统计（按 namespace 升序）
 * @param englishKeyCount      en_us 键总数
 * @param translatedKeyCount   已翻译键总数
 * @param untranslatedKeyCount 未翻译键总数
 * @param coverage             覆盖率（0.0 ~ 1.0）
 * @param status               Mod 级翻译状态
 * @param issues               该 Mod 扫描过程中的非致命问题
 */
public record ModInfo(
		String id,
		String name,
		String version,
		String metadataType,
		String environment,
		String description,
		String license,
		List<String> authors,
		String iconPath,
		String originKind,
		String containingModId,
		List<String> rootPaths,
		List<NamespaceInfo> namespaces,
		int englishKeyCount,
		int translatedKeyCount,
		int untranslatedKeyCount,
		double coverage,
		TranslationStatus status,
		List<ScanIssue> issues) {

	public ModInfo {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(status, "status");
		name = name == null ? id : name;
		version = version == null ? "" : version;
		metadataType = metadataType == null ? "" : metadataType;
		environment = environment == null ? "" : environment;
		description = description == null ? "" : description;
		license = license == null ? "" : license;
		authors = authors == null ? List.of() : List.copyOf(authors);
		originKind = originKind == null ? "" : originKind;
		rootPaths = rootPaths == null ? List.of() : List.copyOf(rootPaths);
		namespaces = namespaces == null ? List.of() : List.copyOf(namespaces);
		issues = issues == null ? List.of() : List.copyOf(issues);
	}
}
