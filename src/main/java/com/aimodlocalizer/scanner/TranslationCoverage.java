package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.TranslationStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * 翻译覆盖率计算（纯函数，无 IO，可单独单测）。
 *
 * <h2>总监拍板的覆盖率口径</h2>
 * <ul>
 *   <li><b>分母</b> = en_us 扁平化后的键数（只看 en_us，不看 zh_cn 是否存在）；</li>
 *   <li><b>已翻译 translated</b> = zh_cn 有该键 && zh 值非空白（{@link String#isBlank()}）&& zh 值 ≠ 英文值；</li>
 *   <li><b>未翻译 untranslated</b> = 分母 - translated，细分为：
 *     <ul>
 *       <li>missing：zh_cn 没有该键；</li>
 *       <li>empty：zh_cn 有该键但值为空白串（空串、空格、全角空格等）；</li>
 *       <li>sameAsEnglish：zh_cn 有非空白值但与英文完全相同；</li>
 *     </ul>
 *   </li>
 *   <li><b>zh_cn 多余键 extraChinese</b> = zh_cn 有而 en_us 没有的键数，只做提示，<b>不进分母</b>；</li>
 *   <li><b>coverage</b> = translated / 分母；分母为 0 时为 0.0（展示为 N/A）。</li>
 * </ul>
 * 注意：<b>绝不能只凭 zh_cn.json 是否存在来判定是否已翻译</b>。
 */
public final class TranslationCoverage {

	private TranslationCoverage() {
	}

	/**
	 * 覆盖率计算结果。
	 *
	 * @param entries                每个 en_us 键一条，按 key 升序
	 * @param englishKeyCount        分母：en_us 键数
	 * @param translatedKeyCount     有效翻译键数
	 * @param untranslatedKeyCount   未翻译键数（= englishKeyCount - translatedKeyCount）
	 * @param missingKeyCount        zh_cn 缺键数
	 * @param emptyKeyCount          zh_cn 值为空白的键数
	 * @param sameAsEnglishKeyCount  zh_cn 非空白但与英文相同的键数
	 * @param extraChineseKeyCount   zh_cn 多余键数（不进分母）
	 * @param coverage               覆盖率（0.0 ~ 1.0）；分母为 0 时为 0.0
	 * @param status                 基于本组数据得出的状态（无英文键时为 {@link TranslationStatus#NO_ENGLISH}）
	 */
	public record Coverage(
			List<LanguageEntry> entries,
			int englishKeyCount,
			int translatedKeyCount,
			int untranslatedKeyCount,
			int missingKeyCount,
			int emptyKeyCount,
			int sameAsEnglishKeyCount,
			int extraChineseKeyCount,
			double coverage,
			TranslationStatus status) {

		public Coverage {
			entries = entries == null ? List.of() : List.copyOf(entries);
			Objects.requireNonNull(status, "status");
		}
	}

	/**
	 * 根据扁平化后的英文/中文键值映射计算覆盖率统计。
	 *
	 * @param english en_us 扁平化键值映射（null 视为空）
	 * @param chinese zh_cn 扁平化键值映射（null 视为空）
	 * @return 覆盖率统计（不可变）
	 */
	public static Coverage compute(Map<String, String> english, Map<String, String> chinese) {
		Map<String, String> en = english == null ? Map.of() : english;
		Map<String, String> zh = chinese == null ? Map.of() : chinese;

		// 用 TreeSet 保证按 key 升序遍历（entries 也按 key 升序）
		TreeSet<String> englishKeys = new TreeSet<>(en.keySet());
		List<LanguageEntry> entries = new ArrayList<>(englishKeys.size());
		int translated = 0;
		int missing = 0;
		int empty = 0;
		int sameAsEnglish = 0;

		for (String key : englishKeys) {
			String englishValue = en.get(key);
			if (englishValue == null) {
				englishValue = "";
			}
			String chineseValue = zh.get(key);
			boolean hasChinese = chineseValue != null;
			boolean isTranslated = hasChinese && !chineseValue.isBlank() && !chineseValue.equals(englishValue);

			if (isTranslated) {
				translated++;
			} else if (!hasChinese) {
				missing++;
			} else if (chineseValue.isBlank()) {
				empty++;
			} else {
				// 有非空白中文值但不构成翻译，只可能是与英文完全相同
				sameAsEnglish++;
			}
			entries.add(new LanguageEntry(key, englishValue, chineseValue, isTranslated));
		}

		int extraChinese = 0;
		for (String key : zh.keySet()) {
			if (!en.containsKey(key)) {
				extraChinese++;
			}
		}

		int englishKeyCount = englishKeys.size();
		int untranslated = englishKeyCount - translated;
		double coverage = englishKeyCount == 0 ? 0.0 : translated / (double) englishKeyCount;

		TranslationStatus status;
		if (englishKeyCount == 0) {
			status = TranslationStatus.NO_ENGLISH;
		} else if (translated == englishKeyCount) {
			status = TranslationStatus.COMPLETE;
		} else if (translated == 0) {
			status = TranslationStatus.UNTRANSLATED;
		} else {
			status = TranslationStatus.PARTIAL;
		}

		return new Coverage(entries, englishKeyCount, translated, untranslated, missing, empty, sameAsEnglish, extraChinese, coverage, status);
	}
}
