package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.EffectiveTranslations.ModEffective;
import com.aimodlocalizer.gui.ModDiffs.ModDiff;
import com.aimodlocalizer.gui.ModDiffs.State;
import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ScanResult;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Phase 5 自动化编排（纯逻辑，文件/发布/弹窗动作通过钩子注入，可单测）。
 *
 * <p>给定一次扫描结果 + 翻译输入文件，完成：</p>
 * <ol>
 *   <li><b>四类 diff</b>（{@link ModDiffs}）：NEW / UPDATED / VERSION_ONLY / UP_TO_DATE；</li>
 *   <li><b>自动做无花费的事</b>：VERSION_ONLY → {@code bumpVersionOnly}（只轻提示，不重译）；UP_TO_DATE → 忽略；
 *       NEW 且已全译（无待译 AI 键）→ 直接播种 {@code markDone}；UPDATED 仅删除 / 无需 AI 的更新 → 清理失效机译 + 发布 + {@code markDone}；</li>
 *   <li><b>失效删除键清理</b>：UPDATED（含候选）涉及的 namespace 交给注入的 {@link RemovedKeyCleaner}
 *       （生产：{@code AiTranslationStore.retainKeys}；人工 zh_cn.json 绝不动，只提示 staleHumanKeys）；</li>
 *   <li><b>按自动化模式分流</b>：
 *       <ul>
 *         <li>ASK：待处理候选非空且当前可弹窗（标题界面/无屏）→ {@code prompt=true}；否则不抢屏，降级通知横幅；</li>
 *         <li>AUTO_TRANSLATE：有 API Key 且队列空闲 → {@code autoTranslate=true}；否则降级仅通知并说明原因；</li>
 *         <li>NOTIFY_ONLY：不弹不翻，只出通知；</li>
 *       </ul></li>
 *   <li><b>去重</b>：同一 decision（模式 + 候选 Mod 版本与差异摘要）只提示/弹窗/自动提交一次；</li>
 *   <li><b>P1 暂不处理</b>：{@link #skipSession(String)} 写入仅内存的 {@code sessionSkipped}，下次启动再问（不落盘）。</li>
 * </ol>
 */
public final class AutomationOrchestrator {

	/** 删除键清理钩子（生产：按 namespace 调 AiTranslationStore.retainKeys；返回本次移除的机译键数）。 */
	@FunctionalInterface
	public interface RemovedKeyCleaner {
		int cleanupRemovedKeys(ModInfo mod, ModEffective effective);

		/**
		 * Y2：带「namespace → 全局英文键并集」的重载（生产实现应覆写此方法，清理时按全局键集保留同 namespace 其它 Mod 的机译）；
		 * 默认退回两参版本（测试/旧实现兼容）。
		 */
		default int cleanupRemovedKeys(ModInfo mod, ModEffective effective, Map<String, java.util.Set<String>> globalEnKeys) {
			return cleanupRemovedKeys(mod, effective);
		}
	}

	/**
	 * 一次评估的决策结果。
	 *
	 * @param id                决策指纹（同一指纹只处理一次）
	 * @param mode              本次评估使用的自动化模式
	 * @param newMods           新 Mod 差异列表
	 * @param updatedMods       有内容更新的 Mod 差异列表
	 * @param versionOnlyMods   仅版本变化（已轻提示，不重译）列表
	 * @param silentCleaned     已静默清理失效机译并 markDone（不询问不调 AI）的 UPDATED 列表
	 * @param seededDone        已全译的新 Mod 直接播种 markDone 的数量
	 * @param candidates        真正需要 AI 处理的候选差异（排除已忽略/本次跳过）
	 * @param promptMods        ASK 模式下需弹询问屏的差异（{@code prompt=true} 时非空）
	 * @param autoTranslateMods AUTO 模式下应直接提交增量队列的 Mod（{@code autoTranslate=true} 时非空）
	 * @param prompt            是否弹询问屏
	 * @param autoTranslate     是否直接自动翻译
	 * @param notifyOnly        是否仅通知（含 ASK 被抑制、AUTO 缺 key/队列忙、NOTIFY_ONLY 模式）
	 * @param notices           逐条提示（日志/横幅用）
	 * @param noticeMessage     汇总后的一句话通知（{@code noticeOnly} 时用于列表页横幅）；无则空串
	 * @param removedFromAi     本轮静默清理掉的失效机译键总数
	 * @param staleHumanKeys    失效人工译文键（只提示不删）
	 * @param outdatedHumanKeys 可能过时的人工译文键（英文更新但人工译文保留）
	 */
	public record Decision(
			String id,
			AutomationMode mode,
			List<ModDiff> newMods,
			List<ModDiff> updatedMods,
			List<ModDiff> versionOnlyMods,
			List<ModDiff> silentCleaned,
			int seededDone,
			List<ModDiff> candidates,
			List<ModDiff> promptMods,
			List<ModInfo> autoTranslateMods,
			boolean prompt,
			boolean autoTranslate,
			boolean notifyOnly,
			List<String> notices,
			String noticeMessage,
			int removedFromAi,
			List<String> staleHumanKeys,
			List<String> outdatedHumanKeys,
			/** N6：本次评估中直接播种 markDone（已全译 NEW）的 Mod id，供客户端刷新缓存 diff 为「无更新」。 */
			List<String> seededModIds,
			/** N6：本次评估中静默清理并 markDone 的 UPDATED Mod id。 */
			List<String> cleanedModIds) {

		public Decision {
			newMods = copy(newMods);
			updatedMods = copy(updatedMods);
			versionOnlyMods = copy(versionOnlyMods);
			silentCleaned = copy(silentCleaned);
			candidates = copy(candidates);
			promptMods = copy(promptMods);
			autoTranslateMods = autoTranslateMods == null ? List.of() : List.copyOf(autoTranslateMods);
			notices = notices == null ? List.of() : List.copyOf(notices);
			noticeMessage = noticeMessage == null ? "" : noticeMessage;
			staleHumanKeys = staleHumanKeys == null ? List.of() : List.copyOf(staleHumanKeys);
			outdatedHumanKeys = outdatedHumanKeys == null ? List.of() : List.copyOf(outdatedHumanKeys);
			seededModIds = seededModIds == null ? List.of() : List.copyOf(seededModIds);
			cleanedModIds = cleanedModIds == null ? List.of() : List.copyOf(cleanedModIds);
		}

		private static List<ModDiff> copy(List<ModDiff> src) {
			return src == null ? List.of() : List.copyOf(src);
		}

		/** 是否有任何需要展示/处理的候选。 */
		public boolean hasCandidates() {
			return !candidates.isEmpty();
		}
	}

	private final IgnoreStore ignoreStore;
	private final ModStateStore stateStore;
	private final RemovedKeyCleaner cleaner;
	private final Runnable publishHook;
	private final Set<String> sessionSkipped = ConcurrentHashMap.newKeySet();
	private final Set<String> seenDecisionIds = ConcurrentHashMap.newKeySet();

	public AutomationOrchestrator(IgnoreStore ignoreStore, ModStateStore stateStore,
			RemovedKeyCleaner cleaner, Runnable publishHook) {
		this.ignoreStore = ignoreStore;
		this.stateStore = stateStore;
		this.cleaner = cleaner;
		this.publishHook = publishHook == null ? () -> { } : publishHook;
	}

	// ------------------------------------------------------------------
	// P1：本次运行内跳过（不落盘，下次启动再问）
	// ------------------------------------------------------------------

	public void skipSession(String modId) {
		if (modId != null) {
			sessionSkipped.add(modId);
		}
	}

	public boolean isSessionSkipped(String modId) {
		return modId != null && sessionSkipped.contains(modId);
	}

	public Set<String> sessionSkipped() {
		return Set.copyOf(sessionSkipped);
	}

	/** 取消本次跳过（例如用户取消忽略后重新纳入处理）。 */
	public void clearSessionSkipped(String modId) {
		if (modId != null) {
			sessionSkipped.remove(modId);
		}
	}

	/** 允许同一决策再次处理（测试/用户主动操作时使用）。 */
	public void forgetDecision(String decisionId) {
		if (decisionId != null) {
			seenDecisionIds.remove(decisionId);
		}
	}

	// ------------------------------------------------------------------
	// 评估
	// ------------------------------------------------------------------

	public Decision evaluate(ScanResult scan, LoadResult loaded, AutomationMode mode,
			boolean hasApiKey, boolean queueActive, boolean canPromptNow, long now) {
		// 旧入口（测试/单 ScanResult 调用）：在内存中构建预计算视图后走统一实现（不读盘、不写 meta）
		return evaluate(ScanAnalysis.computeWith(scan, loaded, stateStore, Map.of()),
				mode, hasApiKey, queueActive, canPromptNow, now);
	}

	/**
	 * 统一评估入口（Y4）：使用后台预计算好的 {@link ScanAnalysis}（UI 线程无需再读文件/算哈希）。
	 */
	public Decision evaluate(ScanAnalysis analysis, AutomationMode mode,
			boolean hasApiKey, boolean queueActive, boolean canPromptNow, long now) {
		AutomationMode m = mode == null ? AutomationMode.ASK : mode;
		ScanAnalysis an = analysis == null ? ScanAnalysis.empty() : analysis;
		ScanResult scan = an.scan();
		Map<String, java.util.Set<String>> globalKeys = an.globalEnKeys();
		List<ModDiff> newMods = new ArrayList<>();
		List<ModDiff> updatedMods = new ArrayList<>();
		List<ModDiff> versionOnly = new ArrayList<>();
		List<ModDiff> silentCleaned = new ArrayList<>();
		List<ModDiff> candidates = new ArrayList<>();
		List<ModInfo> candidateMods = new ArrayList<>();
		List<String> notices = new ArrayList<>();
		Set<String> staleHumanAll = new LinkedHashSet<>();
		Set<String> outdatedHumanAll = new LinkedHashSet<>();
		int seeded = 0;
		int removedFromAi = 0;
		boolean cleanedAny = false;
		List<String> seededIds = new ArrayList<>();
		List<String> cleanedIds = new ArrayList<>();
		// Y5：翻译队列正在写 zh_cn.ai.json 时，本轮不执行删键清理/静默归档（延后到队列结束后的重评估）
		boolean deferCleanup = queueActive;

		if (scan != null && scan.mods() != null) {
			for (ModInfo mod : scan.mods()) {
				if (mod == null || mod.id() == null) {
					continue;
				}
				if (ModFilters.isBuiltin(mod)) {
					continue; // Y1：内置 Mod（minecraft/java/fabricloader 等）不参与自动化候选/通知/翻译/清理
				}
				if (ignoreStore != null && ignoreStore.isIgnored(mod.id())) {
					continue;
				}
				if (sessionSkipped.contains(mod.id())) {
					continue;
				}
				ScanAnalysis.ModAnalysis ma = an.of(mod.id());
				if (ma == null) {
					continue;
				}
				ModDiff diff = ma.diff();
				ModEffective eff = ma.effective();
				staleHumanAll.addAll(eff.staleHumanKeys());
				outdatedHumanAll.addAll(eff.outdatedHumanKeys());

				switch (diff.state()) {
					case UP_TO_DATE -> {
						// 无事可做
					}
					case VERSION_ONLY -> {
						if (stateStore != null) {
							stateStore.bumpVersionOnly(mod.id(), mod.version(), now);
						}
						versionOnly.add(diff);
						notices.add(mod.name() + " 仅版本更新（语言无变化），无需重译");
					}
					case NEW, UPDATED -> {
						boolean isNew = diff.state() == State.NEW;
						if (isNew) {
							newMods.add(diff);
						} else {
							updatedMods.add(diff);
						}
						boolean deletionOnly = diff.isDeletionOnly();
						// 预计算的增量待译数（Y3/Y4）：已成功对应当前英文的 modified 键不再计入
						boolean needsAi = !deletionOnly && ma.plannedNormal() > 0;

						if (needsAi) {
							if (!eff.staleAiKeys().isEmpty() && cleaner != null && !deferCleanup) {
								int removed = cleanup(mod, eff, globalKeys, notices);
								removedFromAi += removed;
								cleanedAny |= removed > 0;
							}
							candidates.add(diff);
							candidateMods.add(mod);
						} else if (isNew) {
							if (stateStore != null) {
								stateStore.markDone(mod.id(), mod.version(), ModStateStore.snapshotsOf(mod), now);
							}
							seeded++;
							seededIds.add(mod.id()); // N6：客户端据此把缓存 diff 刷为「无更新」
						} else if (deferCleanup) {
							// Y5：仅删除/无需 AI 的更新在队列运行期间延后清理与归档
							notices.add(mod.name() + " 的失效机译清理/归档已延后到翻译任务结束后处理");
						} else {
							if (!eff.staleAiKeys().isEmpty() && cleaner != null) {
								int removed = cleanup(mod, eff, globalKeys, notices);
								removedFromAi += removed;
								cleanedAny |= removed > 0;
							}
							if (stateStore != null) {
								stateStore.markDone(mod.id(), mod.version(), ModStateStore.snapshotsOf(mod), now);
							}
							silentCleaned.add(diff);
							cleanedIds.add(mod.id());
							if (deletionOnly) {
								notices.add(mod.name() + " 仅有删除的英文键：已清理 " + diff.removed().size() + " 条失效机译（人工译文保留）");
							}
						}
					}
				}
			}
		}

		if (cleanedAny && publishHook != null) {
			try {
				publishHook.run();
			} catch (RuntimeException e) {
				notices.add("清理后发布资源包失败: " + e.getClass().getSimpleName());
			}
		}
		if (removedFromAi > 0) {
			notices.add("已清理 " + removedFromAi + " 条失效机译（对应英文键已删除）");
		}
		if (!staleHumanAll.isEmpty()) {
			notices.add("人工译文中有 " + staleHumanAll.size() + " 条对应英文已删除（不会自动删，请自行处理）");
		}
		if (!outdatedHumanAll.isEmpty()) {
			notices.add("有 " + outdatedHumanAll.size() + " 条人工译文可能已过时（英文原文已更新，人工译文仍保留）");
		}

		// ---- 去重键：模式 + 候选摘要（不在分流前登记；未真正交付的挂起询问不占用去重，R1）----
		StringBuilder keyBuilder = new StringBuilder(m.name());
		for (ModDiff d : candidates) {
			keyBuilder.append('|').append(d.modId()).append('@').append(d.toVersion())
					.append('#').append(d.brief());
		}
		String decisionId = Integer.toHexString(keyBuilder.toString().hashCode()) + "-" + keyBuilder.length();
		boolean duplicate = !candidates.isEmpty() && seenDecisionIds.contains(decisionId);
		if (duplicate) {
			return new Decision(decisionId, m, newMods, updatedMods, versionOnly, silentCleaned, seeded,
					candidates, List.of(), List.of(), false, false, false, notices, "",
					removedFromAi, new ArrayList<>(staleHumanAll), new ArrayList<>(outdatedHumanAll),
					seededIds, cleanedIds);
		}

		boolean prompt = false;
		boolean auto = false;
		boolean notifyOnly = false;
		List<ModDiff> promptMods = List.of();
		List<ModInfo> autoMods = List.of();
		String noticeMessage = "";
		if (!candidates.isEmpty()) {
			String summary = summary(candidates);
			switch (m) {
				case ASK -> {
					if (canPromptNow) {
						prompt = true;
						promptMods = List.copyOf(candidates);
						seenDecisionIds.add(decisionId); // 询问已交付
					} else {
						// R1：不抢屏 → 由客户端挂起 pendingPrompt（不登记 seen），进标题/打开 /aiml 时补弹并 markPromptDelivered
						notifyOnly = true;
						noticeMessage = summary + " 待处理（未自动弹窗；进入标题界面或输入 /aiml 打开 Mod 管理处理）";
					}
				}
				case AUTO_TRANSLATE -> {
					if (hasApiKey && !queueActive) {
						auto = true;
						autoMods = List.copyOf(candidateMods);
						seenDecisionIds.add(decisionId);
					} else {
						notifyOnly = true;
						noticeMessage = summary + (hasApiKey
								? " 待处理（已有翻译任务正在运行，完成后请重试）"
								: " 待处理；自动翻译需要 API Key，当前降级为仅通知");
					}
				}
				case NOTIFY_ONLY -> {
					notifyOnly = true;
					noticeMessage = summary + " 待处理（仅通知模式：未弹窗、未翻译；输入 /aiml 打开 Mod 管理处理）";
					seenDecisionIds.add(decisionId);
				}
			}
			if (notifyOnly) {
				notices.add(noticeMessage);
			}
		}
		return new Decision(decisionId, m, newMods, updatedMods, versionOnly, silentCleaned, seeded,
				candidates, promptMods, autoMods, prompt, auto, notifyOnly, notices, noticeMessage,
				removedFromAi, new ArrayList<>(staleHumanAll), new ArrayList<>(outdatedHumanAll),
				seededIds, cleanedIds);
	}

	/** R1：客户端真正把挂起的询问屏展示给用户后调用，登记去重（之后同一决策不会重复弹）。 */
	public void markPromptDelivered(String decisionId) {
		if (decisionId != null) {
			seenDecisionIds.add(decisionId);
		}
	}

	private int cleanup(ModInfo mod, ModEffective eff, Map<String, java.util.Set<String>> globalEnKeys, List<String> notices) {
		try {
			int removed = cleaner.cleanupRemovedKeys(mod, eff, globalEnKeys);
			return Math.max(0, removed);
		} catch (RuntimeException e) {
			notices.add("清理 " + mod.name() + " 的失效机译失败: " + e.getClass().getSimpleName());
			return 0;
		}
	}

	private static String summary(List<ModDiff> candidates) {
		int nNew = 0;
		int nUpd = 0;
		int a = 0;
		int mo = 0;
		int r = 0;
		for (ModDiff d : candidates) {
			if (d.state() == State.NEW) {
				nNew++;
			} else {
				nUpd++;
				a += d.added().size();
				mo += d.modified().size();
				r += d.removed().size();
			}
		}
		StringBuilder sb = new StringBuilder("发现 ");
		if (nNew > 0) {
			sb.append(nNew).append(" 个新 Mod");
		}
		if (nUpd > 0) {
			if (nNew > 0) {
				sb.append("、");
			}
			sb.append(nUpd).append(" 个有更新（+").append(a).append(" 新增 ~").append(mo).append(" 修改 -").append(r).append(" 删除）");
		}
		return sb.toString();
	}

	/** 供 GUI 使用：列出某 Mod 对应候选的摘要（按需）。 */
	public static Map<String, ModDiff> byModId(List<ModDiff> diffs) {
		Map<String, ModDiff> out = new java.util.LinkedHashMap<>();
		if (diffs != null) {
			for (ModDiff d : diffs) {
				out.put(d.modId(), d);
			}
		}
		return out;
	}
}
