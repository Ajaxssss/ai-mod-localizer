package com.aimodlocalizer.pack;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一个命名空间的翻译输入（纯 Java 数据）。
 *
 * @param namespace 资源命名空间（assets/&lt;namespace&gt;/lang/），必须满足 {@code [a-z0-9_.-]+} 且不含 {@code ..}
 * @param human     人工译文（手工编写/确认的 {@code zh_cn.json}），优先级最高；null 视为空映射
 * @param generated 机器/AI 译文（{@code zh_cn.ai.json}），优先级最低；null 视为空映射
 */
public record NamespaceTranslations(String namespace, Map<String, String> human, Map<String, String> generated) {

	/** 合法 namespace：小写字母、数字、下划线、点、连字符（且不含 ".."）。 */
	private static final Pattern NAMESPACE_PATTERN = Pattern.compile("^[a-z0-9_.-]+$");

	public NamespaceTranslations {
		if (!isValidNamespace(namespace)) {
			throw new IllegalArgumentException("非法 namespace（必须匹配 [a-z0-9_.-]+ 且不含 ..）: " + namespace);
		}
		human = copyValidated(human, "human");
		generated = copyValidated(generated, "generated");
	}

	/** 校验 namespace 是否安全合法（供加载器/生成器/测试共用）。 */
	public static boolean isValidNamespace(String namespace) {
		return namespace != null && !namespace.isEmpty() && !namespace.contains("..") && NAMESPACE_PATTERN.matcher(namespace).matches();
	}

	private static Map<String, String> copyValidated(Map<String, String> source, String field) {
		if (source == null || source.isEmpty()) {
			return Map.of();
		}
		LinkedHashMap<String, String> copy = new LinkedHashMap<>();
		for (Map.Entry<String, String> entry : source.entrySet()) {
			String key = entry.getKey();
			String value = entry.getValue();
			if (key == null) {
				throw new IllegalArgumentException(field + " 中存在 null 键");
			}
			if (value == null) {
				throw new IllegalArgumentException(field + " 中存在 null 值: key=" + key);
			}
			copy.put(key, value);
		}
		return Collections.unmodifiableMap(copy);
	}
}
