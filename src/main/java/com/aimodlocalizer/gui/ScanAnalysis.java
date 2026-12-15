package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.EffectiveTranslations.ModEffective;
import com.aimodlocalizer.gui.ModDiffs.ModDiff;
import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.pack.TranslationInputLoader;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Phase 5d（Y4）：一次扫描的「后台预计算」结果（纯 Java 可单测）。
 *
 * <p>把原先分散在渲染线程上的重活——读 {@code translations/} 下全部输入 JSON、SHA-256 sourceHash、四类 diff、
 * 有效翻译、增量待译计数（含机译元数据 sidecar 判定）——统一放到扫描后台线程一次性算完并缓存；UI/渲染线程只读这里的快照，
 * 不再读文件、算哈希。</p>
 */
public final class ScanAnalysis {

	/** 单个 Mod 的预计算汇总。 */
	public record ModAnalysis(ModDiff diff, ModEffective effective, int plannedNormal, int plannedForce) {
		public ModAnalysis {
			plannedNormal = Math.max(0, plannedNormal);
			plannedForce = Math.max(0, plannedForce);
		}
	}

	private final ScanResult scan;
	private final LoadResult loaded;
	private final Map<String, Set<String>> globalEnKeys;
	private final Map<String, ModAnalysis> byMod;

	private ScanAnalysis(ScanResult scan, LoadResult loaded, Map<String, Set<String>> globalEnKeys,
			Map<String, ModAnalysis> byMod) {
		this.scan = scan == null ? ScanResult.empty(0L, List.of()) : scan;
		this.loaded = loaded == null ? new LoadResult(List.of(), List.of()) : loaded;
		this.globalEnKeys = globalEnKeys == null ? Map.of() : Collections.unmodifiableMap(globalEnKeys);
		this.byMod = byMod == null ? Map.of() : Collections.unmodifiableMap(byMod);
	}

	/** 空分析（异常兜底/尚未扫描）。 */
	public static ScanAnalysis empty() {
		return new ScanAnalysis(ScanResult.empty(0L, List.of()), null, Map.of(), Map.of());
	}

	/**
	 * 在后台线程调用：从翻译输入目录读取 human/generated 与机译元数据 sidecar，计算全部 Mod 的 diff / 有效翻译 / 待译数。
	 */
	public static ScanAnalysis compute(ScanResult scan, Path translationsDir, ModStateStore state) {
		TranslationInputLoader.LoadResult loaded = new TranslationInputLoader()
				.load(translationsDir == null ? null : translationsDir);
		Map<String, Map<String, String>> meta = loadMetaHashes(scan, translationsDir);
		return computeWith(scan, loaded, state, meta);
	}

	/** 用已加载的输入（测试/编排器旧入口）计算；{@code metaHashesByNamespace} 可为 null。 */
	public static ScanAnalysis computeWith(ScanResult scan, LoadResult loaded, ModStateStore state,
			Map<String, Map<String, String>> metaHashesByNamespace) {
		ScanResult safeScan = scan == null ? ScanResult.empty(0L, List.of()) : scan;
		LoadResult safeLoaded = loaded == null ? new LoadResult(List.of(), List.of()) : loaded;
		Map<String, Set<String>> global = EffectiveTranslations.globalEnKeys(safeScan);
		Map<String, ModAnalysis> byMod = new TreeMap<>();
		if (safeScan.mods() != null) {
			for (ModInfo mod : safeScan.mods()) {
				if (mod == null || mod.id() == null) {
					continue;
				}
				ModRecord baseline = state == null ? null : state.get(mod.id()).orElse(null);
				ModDiff diff = ModDiffs.diff(mod, baseline);
				ModEffective eff = EffectiveTranslations.forMod(mod, safeLoaded, baseline, global);
				List<String> modified = new ArrayList<>();
				if (baseline != null) {
					for (Set<String> keys : ModDiffs.modifiedKeysByNamespace(mod, baseline).values()) {
						modified.addAll(keys);
					}
				}
				int plannedNormal = sumEntries(IncrementalPlanner.plan(mod, eff, modified, false, metaHashesByNamespace));
				int plannedForce = sumEntries(IncrementalPlanner.plan(mod, eff, modified, true, metaHashesByNamespace));
				byMod.put(mod.id(), new ModAnalysis(diff, eff, plannedNormal, plannedForce));
			}
		}
		return new ScanAnalysis(safeScan, safeLoaded, global, byMod);
	}

	private static int sumEntries(List<TranslationCoordinator.NamespaceJob> jobs) {
		int sum = 0;
		for (TranslationCoordinator.NamespaceJob j : jobs) {
			sum += j.entries().size();
		}
		return sum;
	}

	private static Map<String, Map<String, String>> loadMetaHashes(ScanResult scan, Path translationsDir) {
		Map<String, Map<String, String>> out = new TreeMap<>();
		if (scan == null || scan.mods() == null || translationsDir == null) {
			return out;
		}
		AiTranslationStore store = new AiTranslationStore(translationsDir);
		for (ModInfo mod : scan.mods()) {
			if (mod == null || mod.namespaces() == null) {
				continue;
			}
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns != null && ns.namespace() != null && !out.containsKey(ns.namespace())) {
					out.put(ns.namespace(), store.readSourceHashes(ns.namespace()));
				}
			}
		}
		return out;
	}

	public ScanResult scan() {
		return scan;
	}

	public LoadResult loaded() {
		return loaded;
	}

	/** namespace → 全局英文键并集（Y2）。 */
	public Map<String, Set<String>> globalEnKeys() {
		return globalEnKeys;
	}

	public ModAnalysis of(String modId) {
		return byMod.get(modId);
	}

	public Map<String, ModAnalysis> all() {
		return byMod;
	}

	public ModDiff diff(ModInfo mod) {
		ModAnalysis a = mod == null ? null : byMod.get(mod.id());
		return a == null ? null : a.diff();
	}

	public ModEffective effective(ModInfo mod) {
		ModAnalysis a = mod == null ? null : byMod.get(mod.id());
		return a == null ? null : a.effective();
	}

	/** 给定一批 Mod 的预计算待译条目总数（force=false 用 plannedNormal，true 用 plannedForce）；未知 Mod 记 0。 */
	public int plannedCount(List<ModInfo> mods, boolean force) {
		int sum = 0;
		if (mods != null) {
			for (ModInfo mod : mods) {
				if (mod == null) {
					continue;
				}
				ModAnalysis a = byMod.get(mod.id());
				if (a != null) {
					sum += force ? a.plannedForce() : a.plannedNormal();
				}
			}
		}
		return sum;
	}

	/**
	 * N6：返回一份把指定 Mod 的 diff 标记为「无更新（UP_TO_DATE）且 plannedNormal=0」的副本。
	 * 用于首启播种 markDone / 静默清理归档后，让当次 UI 列表不再显示「新 Mod」/「有更新」（无需重扫或重算哈希）。
	 */
	public ScanAnalysis withModsDone(java.util.Collection<String> modIds) {
		if (modIds == null || modIds.isEmpty()) {
			return this;
		}
		Map<String, ModAnalysis> copy = new LinkedHashMap<>(byMod);
		for (String id : modIds) {
			ModAnalysis ma = copy.get(id);
			if (ma == null || ma.diff() == null || ma.diff().state() == ModDiffs.State.UP_TO_DATE) {
				continue;
			}
			ModDiff d = ma.diff();
			ModDiff upToDate = new ModDiff(d.modId(), d.modName(), ModDiffs.State.UP_TO_DATE,
					List.of(), List.of(), List.of(), List.of(), List.of(), false, d.toVersion(), d.toVersion());
			copy.put(id, new ModAnalysis(upToDate, ma.effective(), 0, ma.plannedForce()));
		}
		return new ScanAnalysis(scan, loaded, globalEnKeys, copy);
	}

	/** 调试/测试：所有 Mod 的 planned 汇总快照。 */
	public Map<String, Integer> plannedSummary(boolean force) {
		Map<String, Integer> out = new LinkedHashMap<>();
		byMod.forEach((id, a) -> out.put(id, force ? a.plannedForce() : a.plannedNormal()));
		return out;
	}
}
