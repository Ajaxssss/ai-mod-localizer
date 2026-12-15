package com.aimodlocalizer.scanner.model;

import java.util.Objects;

/**
 * en_us.json 中一个扁平化键的诊断条目（每个 en_us 键对应一条，按 key 升序排列）。
 *
 * @param key          扁平化后的翻译键（嵌套对象用 {@code .} 连接，例如 {@code menu.file.open}）
 * @param englishValue en_us.json 中的英文字符串值（非 null）
 * @param chineseValue zh_cn.json 中该键的字符串值；zh_cn 缺失该键时为 {@code null}
 * @param translated   是否已翻译：当且仅当 zh_cn 有该键、值非空白、且值不等于英文值
 */
public record LanguageEntry(String key, String englishValue, String chineseValue, boolean translated) {

	public LanguageEntry {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(englishValue, "englishValue");
	}
}
