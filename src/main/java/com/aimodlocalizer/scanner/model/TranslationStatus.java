package com.aimodlocalizer.scanner.model;

/**
 * 翻译覆盖状态（可用于单个命名空间 {@link NamespaceInfo} 或整个 Mod {@link ModInfo}）。
 *
 * <ul>
 *   <li>{@link #COMPLETE}：en_us 有键，且全部键都已翻译（translated == total）。</li>
 *   <li>{@link #PARTIAL}：en_us 有键，且 0 &lt; translated &lt; total。</li>
 *   <li>{@link #UNTRANSLATED}：en_us 有键，但 translated == 0（包括 zh_cn 缺失、全部为空或与英文相同的情况）。</li>
 *   <li>{@link #NO_ENGLISH}：没有可用的 en_us（文件缺失，或解析失败 / 解析后 0 键）；即使存在 zh_cn 也归为此类。</li>
 *   <li>{@link #NO_LANGUAGE_FILES}：既没有 en_us 也没有 zh_cn（命名空间通常不会出现，主要用于 Mod 级别：该 Mod 不含任何语言文件）。</li>
 * </ul>
 */
public enum TranslationStatus {
	COMPLETE,
	PARTIAL,
	UNTRANSLATED,
	NO_ENGLISH,
	NO_LANGUAGE_FILES
}
