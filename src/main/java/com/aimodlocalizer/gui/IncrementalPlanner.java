package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.EffectiveTranslations.ModEffective;
import com.aimodlocalizer.gui.EffectiveTranslations.NsEffective;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * M4/P8：增量翻译规划（纯函数，可单测）。
 *
 * <h2>规则</h2>
 * <ul>
 *   <li><b>force = false（增量/续译）</b>：只收 {@code pendingKeys}（en_us 键 − 有效已译）∪ {@code modifiedKeys}（英文原文哈希相对基线变化的键，
 *       即使旧机译仍在也要重译）；</li>
 *   <li><b>force = true（强制重译）</b>：收全部非受保护键（可重译已有 generated 有效机译）；</li>
 *   <li><b>永不收</b>人工保护键（人工 {@code zh_cn.json} 有效键 ∪ jar 自带 zh_cn 有效键）——人工译文是唯一权威，
 *       英文改了也不自动覆盖，只由 {@link EffectiveTranslations} 给出 outdatedHumanKeys 提示；</li>
 *   <li>返回按 {@code mod.namespaces()} 顺序的 namespace 任务（namespace 用 {@link NamespaceInfo#namespace()}，绝不用 modId 代替），
 *       无待收键的 namespace 不产生任务。</li>
 * </ul>
 */
public final class IncrementalPlanner {

	private IncrementalPlanner() {
	}

	/**
	 * @param mod           Mod 扫描结果（英文原文来源）
	 * @param effective     有效翻译信息（可为 null → 仅 jar 口径兜底）
	 * @param modifiedKeys  英文原文相对基线发生变化的键集合（可为 null/空）
	 * @param force         是否强制重译（true 收全部非受保护键）
	 */
	public static List<TranslationCoordinator.NamespaceJob> plan(ModInfo mod, ModEffective effective,
			Collection<String> modifiedKeys, boolean force) {
		List<TranslationCoordinator.NamespaceJob> jobs = new ArrayList<>();
		if (mod == null || mod.namespaces() == null) {
			return jobs;
		}
		ModEffective eff = effective == null ? EffectiveTranslations.fromJarOnly(mod) : effective;
		Set<String> modified = modifiedKeys == null ? Set.of() : new TreeSet<>(modifiedKeys);
		for (NamespaceInfo ns : mod.namespaces()) {
			if (ns == null || ns.namespace() == null || ns.namespace().isBlank()) {
				continue;
			}
			NsEffective ne = eff.namespaces().get(ns.namespace());
			Set<String> protectedKeys = ne == null ? Set.of() : ne.humanProtectedKeys();
			Set<String> pendingSet = ne == null ? Set.of() : ne.pendingKeySet();

			Map<String, String> entries = new LinkedHashMap<>();
			for (LanguageEntry entry : ns.entries()) {
				String key = entry.key();
				if (protectedKeys.contains(key)) {
					continue; // 人工/jar 受保护键：AI 永不覆盖
				}
				boolean include = force || pendingSet.contains(key) || modified.contains(key);
				if (include) {
					entries.put(key, entry.englishValue());
				}
			}
			if (!entries.isEmpty()) {
				jobs.add(new TranslationCoordinator.NamespaceJob(ns.namespace(), entries));
			}
		}
		return jobs;
	}

	/** 便捷重载：仅传入 modified 键（无 namespace 限制）。 */
	public static List<TranslationCoordinator.NamespaceJob> plan(ModInfo mod, ModEffective effective, boolean force) {
		return plan(mod, effective, Set.of(), force);
	}
}
