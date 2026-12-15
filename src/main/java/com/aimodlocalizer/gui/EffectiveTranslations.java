package com.aimodlocalizer.gui;

import com.aimodlocalizer.ai.TranslationCache;
import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.gui.ModStateStore.NamespaceSnapshot;
import com.aimodlocalizer.pack.NamespaceTranslations;
import com.aimodlocalizer.pack.TranslationInputLoader;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 有效翻译口径（Phase 5，纯函数）。<b>不修改</b> Phase 1 的 {@code ScanEngine/TranslationCoverage/ModInfo} 语义：
 * 扫描结果仍是「jar 自带 zh_cn 覆盖率」，这里额外叠加 Phase 2 的翻译输入文件折算"有效覆盖率/状态"。
 *
 * <h2>优先级（有效中文值）</h2>
 * <ol>
 *   <li><b>人工 zh_cn.json</b>（{@code translations/<ns>/zh_cn.json}，最高，受保护永不自动改）；</li>
 *   <li>Mod jar 自带 zh_cn（扫描结果里的有效中文）；</li>
 *   <li>机器 zh_cn.ai.json（AI 译文，最低）。</li>
 * </ol>
 * 「有效已译」= jar zh_cn 有效 ∪ human 有效 ∪ generated 有效（值非空白且不等于英文原文）。
 * {@code pendingKeys} = en_us 键 − 有效已译键（增量翻译/中断恢复据此只翻没翻的）。
 *
 * <h2>失效与过时提示（不自动删人工）</h2>
 * <ul>
 *   <li>{@code staleAiKeys}：zh_cn.ai.json 里有、但当前 en_us 已不存在的键（删除键清理的目标）；</li>
 *   <li>{@code staleHumanKeys}：zh_cn.json 里有、但当前 en_us 已不存在的键（<b>只提示不删</b>）；</li>
 *   <li>{@code outdatedHumanKeys}：人工译文仍有效但基线记录里该键英文 sourceHash 已变化（「英文已更新，人工译文可能过时」提示，不自动改）。</li>
 * </ul>
 */
public final class EffectiveTranslations {

	/** 单个命名空间的有效翻译明细。 */
	public record NsEffective(
			String namespace,
			int englishKeyCount,
			int translatedKeyCount,
			double coverage,
			Map<String, String> effective,
			List<String> pendingKeys,
			List<String> staleAiKeys,
			List<String> staleHumanKeys,
			List<String> outdatedHumanKeys,
			/** 受保护键：人工 zh_cn.json 有效键 ∪ jar 自带 zh_cn 有效键（AI 永不覆盖）。 */
			Set<String> humanProtectedKeys,
			Set<String> pendingKeySet) {

		public NsEffective {
			effective = effective == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(effective));
			pendingKeys = pendingKeys == null ? List.of() : List.copyOf(pendingKeys);
			staleAiKeys = staleAiKeys == null ? List.of() : List.copyOf(staleAiKeys);
			staleHumanKeys = staleHumanKeys == null ? List.of() : List.copyOf(staleHumanKeys);
			outdatedHumanKeys = outdatedHumanKeys == null ? List.of() : List.copyOf(outdatedHumanKeys);
			humanProtectedKeys = humanProtectedKeys == null ? Set.of() : java.util.Collections.unmodifiableSet(new TreeSet<>(humanProtectedKeys));
			pendingKeySet = pendingKeySet == null ? Set.of() : java.util.Collections.unmodifiableSet(new TreeSet<>(pendingKeySet));
		}
	}

	/** 单个 Mod 的聚合有效翻译信息。 */
	public record ModEffective(
			String modId,
			Map<String, NsEffective> namespaces,
			int englishKeyCount,
			int translatedKeyCount,
			double coverage,
			List<String> pendingKeys,
			List<String> staleAiKeys,
			List<String> staleHumanKeys,
			List<String> outdatedHumanKeys) {

		public ModEffective {
			namespaces = namespaces == null ? Map.of() : java.util.Collections.unmodifiableMap(new TreeMap<>(namespaces));
			pendingKeys = pendingKeys == null ? List.of() : List.copyOf(pendingKeys);
			staleAiKeys = staleAiKeys == null ? List.of() : List.copyOf(staleAiKeys);
			staleHumanKeys = staleHumanKeys == null ? List.of() : List.copyOf(staleHumanKeys);
			outdatedHumanKeys = outdatedHumanKeys == null ? List.of() : List.copyOf(outdatedHumanKeys);
		}

		/** 「更新」/「上次未翻完」：还剩多少条未译（待译 = en 键 − 有效已译）。 */
		public int pendingCount() {
			return pendingKeys.size();
		}

		public boolean fullyTranslated() {
			return pendingKeys.isEmpty();
		}
	}

	private EffectiveTranslations() {
	}

	/** 仅有 jar 扫描口径（无输入文件）的快捷入口。 */
	public static ModEffective fromJarOnly(ModInfo mod) {
		return forMod(mod, new TranslationInputLoader.LoadResult(List.of(), List.of()), null);
	}

	/**
	 * 全扫描范围内各命名空间的全部英文键并集（Y2：多 Mod 共用同一 namespace 时，删除键清理与失效机译判定
	 * 必须用全局并集，不能只看单个 Mod 的 en 键，否则会把同 namespace 其它 Mod 的机译误判为失效）。
	 */
	public static Map<String, Set<String>> globalEnKeys(ScanResult scan) {
		Map<String, Set<String>> out = new TreeMap<>();
		if (scan == null || scan.mods() == null) {
			return out;
		}
		for (ModInfo mod : scan.mods()) {
			if (mod == null || mod.namespaces() == null) {
				continue;
			}
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns == null || ns.namespace() == null) {
					continue;
				}
				Set<String> keys = out.computeIfAbsent(ns.namespace(), k -> new TreeSet<>());
				for (LanguageEntry e : ns.entries()) {
					keys.add(e.key());
				}
			}
		}
		return out;
	}

	/** 单 Mod 范围内的全局并集（仅该 Mod 自身，供单测/兜底）。 */
	public static Map<String, Set<String>> globalEnKeysOf(ModInfo mod) {
		return globalEnKeys(new ScanResult(mod == null ? List.of() : List.of(mod), 0, 0, 0, 0, 0, 0, 0.0, List.of(), 0L));
	}

	/** 对扫描结果整体计算（供 GUI/编排器使用）。 */
	public static Map<String, ModEffective> forScan(ScanResult scan, TranslationInputLoader.LoadResult loaded, ModStateStore state) {
		Map<String, ModEffective> out = new LinkedHashMap<>();
		if (scan == null || scan.mods() == null) {
			return out;
		}
		TranslationInputLoader.LoadResult in = loaded == null ? new TranslationInputLoader.LoadResult(List.of(), List.of()) : loaded;
		Map<String, Set<String>> global = globalEnKeys(scan);
		for (ModInfo mod : scan.mods()) {
			if (mod == null) {
				continue;
			}
			ModRecord baseline = state == null ? null : state.get(mod.id()).orElse(null);
			out.put(mod.id(), forMod(mod, in, baseline, global));
		}
		return out;
	}

	/**
	 * 计算单个 Mod 的有效翻译信息。
	 *
	 * @param mod      扫描到的 Mod（英文键来源）
	 * @param loaded   翻译输入文件加载结果（human/generated）
	 * @param baseline 状态基线（可为 null；仅用于 outdatedHumanKeys 判断）
	 */
	public static ModEffective forMod(ModInfo mod, TranslationInputLoader.LoadResult loaded, ModRecord baseline) {
		return forMod(mod, loaded, baseline, globalEnKeysOf(mod));
	}

	/**
	 * 计算单个 Mod 的有效翻译信息（Y2：失效机译/失效人工键按全局命名空间英文键并集判定）。
	 */
	public static ModEffective forMod(ModInfo mod, TranslationInputLoader.LoadResult loaded, ModRecord baseline,
			Map<String, Set<String>> globalEnKeysByNs) {
		if (mod == null) {
			return new ModEffective("", Map.of(), 0, 0, 0.0, List.of(), List.of(), List.of(), List.of());
		}
		Map<String, NamespaceTranslations> inputByNs = new TreeMap<>();
		if (loaded != null && loaded.namespaces() != null) {
			for (NamespaceTranslations nt : loaded.namespaces()) {
				if (nt != null) {
					inputByNs.put(nt.namespace(), nt);
				}
			}
		}
		Map<String, NsEffective> nsOut = new TreeMap<>();
		int totalEn = 0;
		int totalTr = 0;
		Set<String> pendingAll = new LinkedHashSet<>();
		Set<String> staleAiAll = new LinkedHashSet<>();
		Set<String> staleHumanAll = new LinkedHashSet<>();
		Set<String> outdatedHumanAll = new LinkedHashSet<>();

		if (mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns == null || ns.namespace() == null) {
					continue;
				}
				Set<String> globalKeys = globalEnKeysByNs == null ? null : globalEnKeysByNs.get(ns.namespace());
				NsEffective ne = computeNamespace(ns, inputByNs.get(ns.namespace()), baseline, globalKeys);
				nsOut.put(ns.namespace(), ne);
				totalEn += ne.englishKeyCount();
				totalTr += ne.translatedKeyCount();
				pendingAll.addAll(ne.pendingKeys());
				staleAiAll.addAll(ne.staleAiKeys());
				staleHumanAll.addAll(ne.staleHumanKeys());
				outdatedHumanAll.addAll(ne.outdatedHumanKeys());
			}
		}
		double coverage = totalEn == 0 ? 0.0 : totalTr / (double) totalEn;
		return new ModEffective(mod.id(), nsOut, totalEn, totalTr, coverage,
				new ArrayList<>(pendingAll), new ArrayList<>(staleAiAll), new ArrayList<>(staleHumanAll),
				new ArrayList<>(outdatedHumanAll));
	}

	private static NsEffective computeNamespace(NamespaceInfo ns, NamespaceTranslations input, ModRecord baseline,
			Set<String> globalEnKeysForNs) {
		Map<String, String> human = input == null || input.human() == null ? Map.of() : input.human();
		Map<String, String> generated = input == null || input.generated() == null ? Map.of() : input.generated();
		NamespaceSnapshot baseNs = baseline == null || baseline.namespaces() == null ? null : baseline.namespaces().get(ns.namespace());
		Map<String, String> baseHashes = baseNs == null || baseNs.keyHashes() == null ? Map.of() : baseNs.keyHashes();

		Map<String, String> effective = new LinkedHashMap<>();
		List<String> pending = new ArrayList<>();
		Set<String> pendingSet = new TreeSet<>();
		Set<String> protectedKeys = new TreeSet<>();
		Set<String> enKeys = new TreeSet<>();
		List<String> outdatedHuman = new ArrayList<>();

		for (LanguageEntry entry : ns.entries()) {
			String key = entry.key();
			String en = entry.englishValue();
			enKeys.add(key);
			String jarZh = entry.chineseValue();
			boolean jarValid = jarZh != null && !jarZh.isBlank() && !jarZh.equals(en);
			String humanVal = human.get(key);
			boolean humanValid = humanVal != null && !humanVal.isBlank() && !humanVal.equals(en);
			String genVal = generated.get(key);
			boolean genValid = genVal != null && !genVal.isBlank() && !genVal.equals(en);

			if (humanValid) {
				protectedKeys.add(key);
				effective.put(key, humanVal);
				String oldHash = baseHashes.get(key);
				if (oldHash != null && !oldHash.equals(TranslationCache.sourceHash(en))) {
					outdatedHuman.add(key);
				}
			} else if (jarValid) {
				protectedKeys.add(key);
				effective.put(key, jarZh);
			} else if (genValid) {
				effective.put(key, genVal);
			} else {
				pending.add(key);
				pendingSet.add(key);
			}
		}

		// Y2：失效判定用「该 namespace 全局英文键并集」；未提供时退回本 Mod 自身 en 键
		Set<String> validEn = globalEnKeysForNs == null ? enKeys : globalEnKeysForNs;
		List<String> staleAi = new ArrayList<>();
		for (String k : generated.keySet()) {
			if (!validEn.contains(k)) {
				staleAi.add(k);
			}
		}
		List<String> staleHuman = new ArrayList<>();
		for (String k : human.keySet()) {
			if (!validEn.contains(k)) {
				staleHuman.add(k);
			}
		}

		int en = enKeys.size();
		int tr = effective.size();
		double cov = en == 0 ? 0.0 : tr / (double) en;
		return new NsEffective(ns.namespace(), en, tr, cov, effective, pending, staleAi, staleHuman, outdatedHuman,
				protectedKeys, pendingSet);
	}
}
