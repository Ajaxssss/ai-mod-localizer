package com.aimodlocalizer.gui;

import com.aimodlocalizer.ai.TranslationCache;
import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.gui.ModStateStore.NamespaceSnapshot;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * M3：Mod 更新检测（纯函数，不依赖 Minecraft / 文件系统，可单测）。
 *
 * <p>逐项比对本轮扫描到的英文键哈希与 {@link ModStateStore.ModRecord} 基线：</p>
 * <ul>
 *   <li><b>NEW</b>：没有基线记录（首次见到 / 档案丢失）；added=当前全部键；</li>
 *   <li><b>UPDATED</b>：有基线且 added / modified / removed / namespacesAdded / namespacesRemoved 任一非空；</li>
 *   <li><b>VERSION_ONLY</b>：有基线、英文内容（键集合与每键英文哈希）完全没变，只有版本号不同 → 轻提示不重译；</li>
 *   <li><b>UP_TO_DATE</b>：有基线、内容与版本都无变化。</li>
 * </ul>
 * <p>namespace 增减：基线没有的新 namespace 的全部键记 ADDED（并列入 namespacesAdded）；消失的 namespace 的旧键全部记 REMOVED
 * （并列入 namespacesRemoved）。删除的英文键不删状态中其他记录，由 {@link ModStateStore#markDone} 以新的基线整体替换。</p>
 */
public final class ModDiffs {

	public enum State {
		NEW,
		UPDATED,
		VERSION_ONLY,
		UP_TO_DATE
	}

	/**
	 * 一个 Mod 的差异结论。
	 *
	 * @param modId             Mod id
	 * @param modName           显示名（用于 UI 文案）
	 * @param state             四类结论之一
	 * @param added             新增英文键（含新 namespace 的全部键）
	 * @param modified          英文原文哈希变化的键
	 * @param removed           被删除的英文键（含消失 namespace 的旧键）
	 * @param namespacesAdded   新增命名空间
	 * @param namespacesRemoved 消失命名空间
	 * @param versionChanged    版本号是否变化
	 * @param fromVersion       基线版本（NEW 时为空串）
	 * @param toVersion         当前版本
	 */
	public record ModDiff(
			String modId,
			String modName,
			State state,
			List<String> added,
			List<String> modified,
			List<String> removed,
			List<String> namespacesAdded,
			List<String> namespacesRemoved,
			boolean versionChanged,
			String fromVersion,
			String toVersion) {

		public ModDiff {
			modId = modId == null ? "" : modId;
			modName = modName == null || modName.isEmpty() ? modId : modName;
			added = added == null ? List.of() : List.copyOf(added);
			modified = modified == null ? List.of() : List.copyOf(modified);
			removed = removed == null ? List.of() : List.copyOf(removed);
			namespacesAdded = namespacesAdded == null ? List.of() : List.copyOf(namespacesAdded);
			namespacesRemoved = namespacesRemoved == null ? List.of() : List.copyOf(namespacesRemoved);
			fromVersion = fromVersion == null ? "" : fromVersion;
			toVersion = toVersion == null ? "" : toVersion;
		}

		/** 英文内容是否有任何变化（added/modified/removed/ns 增删）。 */
		public boolean contentChanged() {
			return !added.isEmpty() || !modified.isEmpty() || !removed.isEmpty()
					|| !namespacesAdded.isEmpty() || !namespacesRemoved.isEmpty();
		}

		/** UPDATED 但只有删除（无新增/修改/新 namespace）→ 静默清理旧机译，不询问、不调 AI。 */
		public boolean isDeletionOnly() {
			return state == State.UPDATED && added.isEmpty() && modified.isEmpty() && namespacesAdded.isEmpty();
		}

		/** 一句话摘要（UI/通知）：如「+3 新增 ~1 修改 -2 删除」。 */
		public String brief() {
			String s = "+" + added.size() + " 新增 ~" + modified.size() + " 修改 -" + removed.size() + " 删除";
			if (!namespacesAdded.isEmpty()) {
				s += " +" + namespacesAdded.size() + " 命名空间";
			}
			if (!namespacesRemoved.isEmpty()) {
				s += " -" + namespacesRemoved.size() + " 命名空间";
			}
			return s;
		}
	}

	private ModDiffs() {
	}

	/**
	 * 计算一个 Mod 相对基线的差异。
	 *
	 * @param mod      本轮扫描结果
	 * @param baseline 基线记录（可为 null → NEW）
	 */
	public static ModDiff diff(ModInfo mod, ModRecord baseline) {
		Objects.requireNonNull(mod, "mod");
		String modId = mod.id();
		String modName = mod.name();
		String toVersion = mod.version() == null ? "" : mod.version();
		if (baseline == null) {
			TreeMap<String, String> allKeys = collectCurrentKeys(mod);
			List<String> nsNames = new ArrayList<>();
			if (mod.namespaces() != null) {
				for (NamespaceInfo ns : mod.namespaces()) {
					if (ns != null && ns.namespace() != null) {
						nsNames.add(ns.namespace());
					}
				}
			}
			return new ModDiff(modId, modName, State.NEW, new ArrayList<>(allKeys.keySet()), List.of(), List.of(),
					nsNames, List.of(), false, "", toVersion);
		}

		TreeSet<String> added = new TreeSet<>();
		TreeSet<String> modified = new TreeSet<>();
		TreeSet<String> removed = new TreeSet<>();
		TreeSet<String> nsAdded = new TreeSet<>();
		TreeSet<String> nsRemoved = new TreeSet<>();

		Map<String, NamespaceSnapshot> baseNs = baseline.namespaces() == null ? Map.of() : baseline.namespaces();
		Map<String, NamespaceInfo> curNs = new TreeMap<>();
		if (mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns != null && ns.namespace() != null) {
					curNs.put(ns.namespace(), ns);
				}
			}
		}

		// 当前 namespace：新增 / 比对
		for (Map.Entry<String, NamespaceInfo> e : curNs.entrySet()) {
			String ns = e.getKey();
			Map<String, String> curKeys = currentKeyHashes(e.getValue());
			NamespaceSnapshot base = baseNs.get(ns);
			if (base == null) {
				nsAdded.add(ns);
				added.addAll(curKeys.keySet());
				continue;
			}
			Map<String, String> baseKeys = base.keyHashes() == null ? Map.of() : base.keyHashes();
			for (Map.Entry<String, String> ke : curKeys.entrySet()) {
				String key = ke.getKey();
				String hash = ke.getValue();
				String oldHash = baseKeys.get(key);
				if (oldHash == null) {
					added.add(key);
				} else if (!oldHash.equals(hash)) {
					modified.add(key);
				}
			}
			for (String oldKey : baseKeys.keySet()) {
				if (!curKeys.containsKey(oldKey)) {
					removed.add(oldKey);
				}
			}
		}
		// 消失的 namespace
		for (Map.Entry<String, NamespaceSnapshot> e : baseNs.entrySet()) {
			if (!curNs.containsKey(e.getKey())) {
				nsRemoved.add(e.getKey());
				if (e.getValue() != null && e.getValue().keyHashes() != null) {
					removed.addAll(e.getValue().keyHashes().keySet());
				}
			}
		}

		boolean versionChanged = !toVersion.equals(baseline.version() == null ? "" : baseline.version());
		boolean contentChanged = !added.isEmpty() || !modified.isEmpty() || !removed.isEmpty()
				|| !nsAdded.isEmpty() || !nsRemoved.isEmpty();
		State state = contentChanged ? State.UPDATED : (versionChanged ? State.VERSION_ONLY : State.UP_TO_DATE);
		return new ModDiff(modId, modName, state, new ArrayList<>(added), new ArrayList<>(modified),
				new ArrayList<>(removed), new ArrayList<>(nsAdded), new ArrayList<>(nsRemoved),
				versionChanged, baseline.version() == null ? "" : baseline.version(), toVersion);
	}

	/** 当前 Mod 每个 namespace 的 key -> sourceHash(英文原文)。 */
	public static Map<String, Map<String, String>> currentKeyHashes(ModInfo mod) {
		Map<String, Map<String, String>> out = new TreeMap<>();
		if (mod != null && mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns != null && ns.namespace() != null) {
					out.put(ns.namespace(), currentKeyHashes(ns));
				}
			}
		}
		return out;
	}

	private static Map<String, String> currentKeyHashes(NamespaceInfo ns) {
		Map<String, String> out = new LinkedHashMap<>();
		if (ns.entries() != null) {
			for (LanguageEntry entry : ns.entries()) {
				out.put(entry.key(), TranslationCache.sourceHash(entry.englishValue()));
			}
		}
		return out;
	}

	private static TreeMap<String, String> collectCurrentKeys(ModInfo mod) {
		TreeMap<String, String> keys = new TreeMap<>();
		if (mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns == null || ns.entries() == null) {
					continue;
				}
				for (LanguageEntry e : ns.entries()) {
					keys.put(e.key(), e.englishValue());
				}
			}
		}
		return keys;
	}

	/**
	 * 从基线键哈希提取「英文原文被修改」的键（键在基线与当前都存在但 sourceHash 不同）。
	 * 用于增量翻译：modified 键即便旧机译仍存在也要重译。
	 */
	public static Map<String, java.util.Set<String>> modifiedKeysByNamespace(ModInfo mod, ModRecord baseline) {
		Map<String, java.util.Set<String>> out = new TreeMap<>();
		if (mod == null || baseline == null || baseline.namespaces() == null || mod.namespaces() == null) {
			return out;
		}
		for (NamespaceInfo ns : mod.namespaces()) {
			if (ns == null || ns.namespace() == null) {
				continue;
			}
			NamespaceSnapshot base = baseline.namespaces().get(ns.namespace());
			if (base == null || base.keyHashes() == null) {
				continue;
			}
			java.util.Set<String> modKeys = new TreeSet<>();
			for (Map.Entry<String, String> e : currentKeyHashes(ns).entrySet()) {
				String oldHash = base.keyHashes().get(e.getKey());
				if (oldHash != null && !oldHash.equals(e.getValue())) {
					modKeys.add(e.getKey());
				}
			}
			if (!modKeys.isEmpty()) {
				out.put(ns.namespace(), modKeys);
			}
		}
		return out;
	}
}
