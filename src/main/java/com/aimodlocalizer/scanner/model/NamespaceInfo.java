package com.aimodlocalizer.scanner.model;

import java.util.List;
import java.util.Objects;

/**
 * 单个资源命名空间（{@code assets/<namespace>/lang/}）的翻译覆盖统计。
 *
 * <h2>覆盖率口径</h2>
 * <ul>
 *   <li>分母 {@code englishKeyCount} = en_us.json 递归扁平化后的字符串键数量；</li>
 *   <li>{@code translatedKeyCount} = zh_cn 有该键、值非空白、且值 ≠ 英文值的键数量；</li>
 *   <li>{@code untranslatedKeyCount = englishKeyCount - translatedKeyCount}，细分为
 *       {@code missingKeyCount}（zh 缺键）+ {@code emptyKeyCount}（zh 值为空白）+ {@code sameAsEnglishKeyCount}（zh 值与英文相同）；</li>
 *   <li>{@code extraChineseKeyCount} = zh_cn 有而 en_us 没有的键数量，只做提示、<b>不进入分母</b>；</li>
 *   <li>{@code coverage = englishKeyCount == 0 ? 0.0 : translatedKeyCount / (double) englishKeyCount}（0 键时覆盖率不适用）。</li>
 * </ul>
 *
 * @param namespace             资源命名空间，即 {@code assets/} 下的目录名（不写死为 modid）
 * @param entries               每个 en_us 键一条，按 key 升序
 * @param hasEnglishFile        是否找到了 {@code lang/en_us.json} 文件（存在即可；解析失败时该标志仍为 true，但英文键数为 0）
 * @param hasChineseFile        是否找到了 {@code lang/zh_cn.json} 文件（同上）
 * @param englishKeyCount       en_us 扁平化后的键数量（分母）
 * @param translatedKeyCount    有效翻译的键数量
 * @param untranslatedKeyCount  未翻译键数量（= englishKeyCount - translatedKeyCount）
 * @param missingKeyCount       zh_cn 缺少该键的数量
 * @param emptyKeyCount         zh_cn 该键值为空白字符串的数量
 * @param sameAsEnglishKeyCount zh_cn 该键值非空白但与英文完全相同的数量
 * @param extraChineseKeyCount  zh_cn 中多出来的键数量（不进入分母）
 * @param coverage              覆盖率（0.0 ~ 1.0）；englishKeyCount == 0 时为 0.0
 * @param status                翻译状态
 */
public record NamespaceInfo(
		String namespace,
		List<LanguageEntry> entries,
		boolean hasEnglishFile,
		boolean hasChineseFile,
		int englishKeyCount,
		int translatedKeyCount,
		int untranslatedKeyCount,
		int missingKeyCount,
		int emptyKeyCount,
		int sameAsEnglishKeyCount,
		int extraChineseKeyCount,
		double coverage,
		TranslationStatus status) {

	public NamespaceInfo {
		Objects.requireNonNull(namespace, "namespace");
		Objects.requireNonNull(status, "status");
		entries = entries == null ? List.of() : List.copyOf(entries);
	}
}
