package com.aimodlocalizer.ai;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link TranslationValidator} 的校验与解析口径测试。 */
class TranslationValidatorTest {

	private static Map<String, String> map(String... pairs) {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < pairs.length; i += 2) {
			m.put(pairs[i], pairs[i + 1]);
		}
		return m;
	}

	@Test
	void validJsonPasses() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Apple", "b", "Banana"),
				"{\"a\":\"苹果\",\"b\":\"香蕉\"}");
		assertTrue(r.valid());
		assertEquals(Map.of("a", "苹果", "b", "香蕉"), r.translations());
		assertTrue(r.issues().isEmpty());
	}

	@Test
	void markdownFenceIsTolerated() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Apple"),
				"```json\n{\"a\":\"苹果\"}\n```");
		assertTrue(r.valid());
		assertEquals("苹果", r.translations().get("a"));
	}

	@Test
	void missingKeyFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Apple", "b", "Banana"),
				"{\"a\":\"苹果\"}");
		assertFalse(r.valid());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("缺失 key: b")));
	}

	@Test
	void extraKeyFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Apple"),
				"{\"a\":\"苹果\",\"extra\":\"多余\"}");
		assertFalse(r.valid());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("多余 key: extra")));
	}

	@Test
	void invalidJsonFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(map("a", "Apple"), "不是 JSON");
		assertFalse(r.valid());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("JSON 解析失败")));
	}

	@Test
	void emptyContentFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(map("a", "Apple"), "");
		assertFalse(r.valid());
	}

	@Test
	void placeholderMismatchFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Kill %s with %d coins"),
				"{\"a\":\"击杀 %s\"}");
		assertFalse(r.valid());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("占位符不一致")));
	}

	@Test
	void placeholderPreservedPasses() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Hello %s, you have %1$d coins"),
				"{\"a\":\"你好 %s，你有 %1$d 枚硬币\"}");
		assertTrue(r.valid());
	}

	@Test
	void unindexedPlaceholderOrderMismatchFails() {
		// %s %d → %d %s：无索引占位符顺序颠倒，必须判失败
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Kill %s with %d coins"),
				"{\"a\":\"用 %d 击杀 %s\"}");
		assertFalse(r.valid());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("占位符不一致")));
	}

	@Test
	void unindexedPlaceholderOrderPreservedPasses() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "%s %d"),
				"{\"a\":\"%s %d\"}");
		assertTrue(r.valid());
	}

	@Test
	void indexedPlaceholderReorderPasses() {
		// 有索引占位符 %1$s/%2$s 表达顺序语义，译文重排合法
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "%1$s %2$s"),
				"{\"a\":\"%2$s %1$s\"}");
		assertTrue(r.valid());
	}

	@Test
	void mixedPlaceholdersOnlyUnindexedOrderMatters() {
		// 无索引 %s 顺序保持 + 有索引重排 → 通过
		TranslationValidator.ValidationResult ok = TranslationValidator.validate(
				map("a", "%s %1$s %2$s"),
				"{\"a\":\"%s %2$s %1$s\"}");
		assertTrue(ok.valid());
		// 无索引 %s %d 顺序颠倒 → 失败
		TranslationValidator.ValidationResult bad = TranslationValidator.validate(
				map("a", "%s %d %1$s"),
				"{\"a\":\"%d %s %1$s\"}");
		assertFalse(bad.valid());
	}

	@Test
	void formatCodeMismatchFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "§aGreen §lBold"),
				"{\"a\":\"§a绿色\"}");
		assertFalse(r.valid());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("格式码不一致")));
	}

	@Test
	void hexColorFormatCodePreservedPasses() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "§x§R§R§G§G§B§BCustom"),
				"{\"a\":\"§x§R§R§G§G§B§B自定义\"}");
		assertTrue(r.valid());
	}

	@Test
	void newlineCountMismatchFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Line1\nLine2\nLine3"),
				"{\"a\":\"第一行\"}");
		assertFalse(r.valid());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("换行符数量不一致")));
	}

	@Test
	void newlineCountPreservedPasses() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Line1\nLine2"),
				"{\"a\":\"第一行\\n第二行\"}");
		assertTrue(r.valid());
	}

	@Test
	void nonStringValueFails() {
		TranslationValidator.ValidationResult r = TranslationValidator.validate(
				map("a", "Apple"),
				"{\"a\":123}");
		assertFalse(r.valid());
	}

	@Test
	void parseTranslationJsonRejectsNonObject() {
		assertThrows(IllegalArgumentException.class, () -> TranslationValidator.parseTranslationJson("[1,2,3]"));
	}
}
