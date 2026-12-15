package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.TranslationCoverage.Coverage;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.TranslationStatus;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link TranslationCoverage} 纯函数口径测试。 */
class TranslationCoverageTest {

	private static Map<String, String> map(String... pairs) {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < pairs.length; i += 2) {
			m.put(pairs[i], pairs[i + 1]);
		}
		return m;
	}

	@Test
	void fullyTranslatedIsComplete() {
		Coverage c = TranslationCoverage.compute(map("b", "Banana", "a", "Apple"), map("a", "苹果", "b", "香蕉"));
		assertEquals(2, c.englishKeyCount());
		assertEquals(2, c.translatedKeyCount());
		assertEquals(0, c.untranslatedKeyCount());
		assertEquals(0, c.missingKeyCount());
		assertEquals(0, c.emptyKeyCount());
		assertEquals(0, c.sameAsEnglishKeyCount());
		assertEquals(0, c.extraChineseKeyCount());
		assertEquals(1.0, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.COMPLETE, c.status());

		List<LanguageEntry> entries = c.entries();
		assertEquals(2, entries.size());
		// entries 按 key 升序（与 en 映射的插入顺序无关）
		assertEquals("a", entries.get(0).key());
		assertEquals("Apple", entries.get(0).englishValue());
		assertEquals("苹果", entries.get(0).chineseValue());
		assertTrue(entries.get(0).translated());
		assertEquals("b", entries.get(1).key());
		assertEquals("Banana", entries.get(1).englishValue());
		assertEquals("香蕉", entries.get(1).chineseValue());
		assertTrue(entries.get(1).translated());
	}

	@Test
	void partialWithMissingEmptyAndSameAsEnglish() {
		// k1 已译；k2 缺键；k3 空白值；k4 与英文相同；k5 已译
		Coverage c = TranslationCoverage.compute(
				map("k1", "One", "k2", "Two", "k3", "Three", "k4", "Four", "k5", "Five"),
				map("k1", "一", "k3", "   ", "k4", "Four", "k5", "五"));
		assertEquals(5, c.englishKeyCount());
		assertEquals(2, c.translatedKeyCount());
		assertEquals(3, c.untranslatedKeyCount());
		assertEquals(1, c.missingKeyCount());
		assertEquals(1, c.emptyKeyCount());
		assertEquals(1, c.sameAsEnglishKeyCount());
		assertEquals(0, c.extraChineseKeyCount());
		assertEquals(0.4, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.PARTIAL, c.status());
		assertEquals(c.missingKeyCount() + c.emptyKeyCount() + c.sameAsEnglishKeyCount(), c.untranslatedKeyCount());

		List<LanguageEntry> entries = c.entries();
		assertEquals(List.of("k1", "k2", "k3", "k4", "k5"), entries.stream().map(LanguageEntry::key).toList());
		assertTrue(entries.get(0).translated());
		assertEquals("一", entries.get(0).chineseValue());

		LanguageEntry missing = entries.get(1);
		assertEquals("k2", missing.key());
		assertEquals("Two", missing.englishValue());
		assertNull(missing.chineseValue());
		assertFalse(missing.translated());

		LanguageEntry empty = entries.get(2);
		assertEquals("k3", empty.key());
		assertEquals("   ", empty.chineseValue());
		assertFalse(empty.translated());

		LanguageEntry same = entries.get(3);
		assertEquals("k4", same.key());
		assertEquals("Four", same.chineseValue());
		assertFalse(same.translated());

		assertTrue(entries.get(4).translated());
	}

	@Test
	void missingChineseFileMeansUntranslated() {
		Coverage c = TranslationCoverage.compute(map("a", "Apple", "b", "Banana"), Map.of());
		assertEquals(2, c.englishKeyCount());
		assertEquals(0, c.translatedKeyCount());
		assertEquals(2, c.untranslatedKeyCount());
		assertEquals(2, c.missingKeyCount());
		assertEquals(0, c.emptyKeyCount());
		assertEquals(0, c.sameAsEnglishKeyCount());
		assertEquals(0, c.extraChineseKeyCount());
		assertEquals(0.0, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.UNTRANSLATED, c.status());
		assertTrue(c.entries().stream().noneMatch(LanguageEntry::translated));
		assertTrue(c.entries().stream().allMatch(e -> e.chineseValue() == null));
	}

	@Test
	void noEnglishKeysIsNoEnglishEvenWithChinese() {
		Coverage c = TranslationCoverage.compute(Map.of(), map("a", "苹果", "b", "香蕉"));
		assertEquals(0, c.englishKeyCount());
		assertEquals(0, c.translatedKeyCount());
		assertEquals(0, c.untranslatedKeyCount());
		assertEquals(0, c.missingKeyCount());
		assertEquals(0, c.emptyKeyCount());
		assertEquals(0, c.sameAsEnglishKeyCount());
		assertEquals(2, c.extraChineseKeyCount());
		assertEquals(0.0, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, c.status());
		assertTrue(c.entries().isEmpty());
	}

	@Test
	void extraChineseKeysAreNotPartOfDenominator() {
		Coverage c = TranslationCoverage.compute(
				map("a", "Apple", "b", "Banana"),
				map("a", "苹果", "b", "香蕉", "extra1", "多余一", "extra2", "多余二"));
		assertEquals(2, c.englishKeyCount());
		assertEquals(2, c.translatedKeyCount());
		assertEquals(0, c.untranslatedKeyCount());
		assertEquals(2, c.extraChineseKeyCount());
		assertEquals(1.0, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.COMPLETE, c.status());
	}

	@Test
	void emptyEnglishMapGivesZeroKeysAndNoEnglish() {
		Coverage c = TranslationCoverage.compute(Map.of(), Map.of());
		assertEquals(0, c.englishKeyCount());
		assertEquals(0, c.translatedKeyCount());
		assertEquals(0, c.untranslatedKeyCount());
		assertEquals(0, c.extraChineseKeyCount());
		assertEquals(0.0, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, c.status());
		assertTrue(c.entries().isEmpty());
	}

	@Test
	void nullMapsAreTreatedAsEmpty() {
		Coverage c = TranslationCoverage.compute(null, null);
		assertEquals(0, c.englishKeyCount());
		assertEquals(0.0, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, c.status());
		assertTrue(c.entries().isEmpty());
	}

	@Test
	void blankValuesAndWhitespaceBoundaries() {
		// a: " A" 非空白且不等于 "A" → 已译；b: 全角空格 → 空白 → empty；c: 等于英文 → sameAsEnglish；d: "D " → 已译
		Coverage c = TranslationCoverage.compute(
				map("a", "A", "b", "B", "c", "C", "d", "D"),
				map("a", " A", "b", "\u3000", "c", "C", "d", "D "));
		assertEquals(4, c.englishKeyCount());
		assertEquals(2, c.translatedKeyCount());
		assertEquals(2, c.untranslatedKeyCount());
		assertEquals(0, c.missingKeyCount());
		assertEquals(1, c.emptyKeyCount());
		assertEquals(1, c.sameAsEnglishKeyCount());
		assertEquals(0.5, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.PARTIAL, c.status());

		assertTrue(c.entries().get(0).translated()); // a
		assertFalse(c.entries().get(1).translated()); // b：全角空格算空白
		assertEquals("\u3000", c.entries().get(1).chineseValue());
		assertFalse(c.entries().get(2).translated()); // c：与英文相同
		assertTrue(c.entries().get(3).translated()); // d：尾部空格 → 与英文不同
	}

	@Test
	void tabAndNewlineOnlyValuesCountAsEmpty() {
		Coverage c = TranslationCoverage.compute(map("a", "A", "b", "B"), map("a", "\t\n ", "b", ""));
		assertEquals(0, c.translatedKeyCount());
		assertEquals(2, c.emptyKeyCount());
		assertEquals(0, c.missingKeyCount());
		assertEquals(0, c.sameAsEnglishKeyCount());
		assertEquals(0.0, c.coverage(), 1e-9);
		assertEquals(TranslationStatus.UNTRANSLATED, c.status());
	}
}
