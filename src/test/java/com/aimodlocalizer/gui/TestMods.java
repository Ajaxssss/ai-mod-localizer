package com.aimodlocalizer.gui;

import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.TranslationStatus;

import java.util.List;

/** Phase 5 测试夹具：构造扫描结果模型（纯数据）。 */
final class TestMods {

	private TestMods() {
	}

	/** 未翻译条目（zh 缺失）。 */
	static LanguageEntry en(String key, String english) {
		return new LanguageEntry(key, english, null, false);
	}

	/** jar 自带有效中文译文（受保护，AI 不覆盖）。 */
	static LanguageEntry jar(String key, String english, String chinese) {
		return new LanguageEntry(key, english, chinese, true);
	}

	static NamespaceInfo ns(String namespace, LanguageEntry... entries) {
		List<LanguageEntry> list = List.of(entries);
		int en = list.size();
		int translated = (int) list.stream().filter(LanguageEntry::translated).count();
		return new NamespaceInfo(namespace, list, true, false, en, translated, en - translated,
				en - translated, 0, 0, 0, en == 0 ? 0.0 : translated / (double) en,
				translated == en ? TranslationStatus.COMPLETE : (translated == 0 ? TranslationStatus.UNTRANSLATED : TranslationStatus.PARTIAL));
	}

	static ModInfo mod(String id, String version, NamespaceInfo... namespaces) {
		return mod(id, id.toUpperCase() + " Name", version, namespaces);
	}

	static ModInfo mod(String id, String name, String version, NamespaceInfo... namespaces) {
		List<NamespaceInfo> nsList = List.of(namespaces);
		int en = nsList.stream().mapToInt(NamespaceInfo::englishKeyCount).sum();
		int tr = nsList.stream().mapToInt(NamespaceInfo::translatedKeyCount).sum();
		return new ModInfo(id, name, version, "fabric", "CLIENT", "", "", List.of(), null,
				"PATH", null, List.of("/tmp/" + id), nsList, en, tr, en - tr,
				en == 0 ? 0.0 : tr / (double) en, tr == en ? TranslationStatus.COMPLETE : TranslationStatus.UNTRANSLATED,
				List.of());
	}

	static com.aimodlocalizer.scanner.model.ScanResult scan(ModInfo... mods) {
		List<ModInfo> list = List.of(mods);
		int en = list.stream().mapToInt(ModInfo::englishKeyCount).sum();
		int tr = list.stream().mapToInt(ModInfo::translatedKeyCount).sum();
		int ns = list.stream().mapToInt(m -> m.namespaces().size()).sum();
		int withLang = (int) list.stream().filter(m -> !m.namespaces().isEmpty()).count();
		return new com.aimodlocalizer.scanner.model.ScanResult(list, list.size(), withLang, ns, en, tr, en - tr,
				en == 0 ? 0.0 : tr / (double) en, List.of(), 0L);
	}
}
