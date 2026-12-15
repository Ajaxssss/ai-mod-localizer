package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.AutomationOrchestrator.Decision;
import com.aimodlocalizer.gui.ModDiffs.ModDiff;
import com.aimodlocalizer.pack.NamespaceTranslations;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 5 自动化编排：四类 diff → 自动无花费动作 → 三模式分流 → 去重/忽略/P1 内存跳过。 */
class AutomationOrchestratorTest {

	private static final LoadResult EMPTY = new LoadResult(List.of(), List.of());

	private static LoadResult loaded(String ns, Map<String, String> human, Map<String, String> gen) {
		return new LoadResult(List.of(new NamespaceTranslations(ns, human, gen)), List.of());
	}

	private static void markBaseline(ModStateStore state, ModInfo mod, long now) {
		state.markDone(mod.id(), mod.version(), ModStateStore.snapshotsOf(mod), now);
	}

	@Test
	void askModePromptsForNewUntranslatedModWhenScreenAllows() {
		ModStateStore state = ModStateStore.inMemory();
		IgnoreStore ignore = IgnoreStore.inMemory();
		AtomicInteger publish = new AtomicInteger();
		AutomationOrchestrator orch = new AutomationOrchestrator(ignore, state, (m, e) -> 0, publish::incrementAndGet);
		ModInfo mod = TestMods.mod("newmod", "New Mod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));

		Decision d = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 100L);
		assertTrue(d.prompt());
		assertFalse(d.autoTranslate());
		assertFalse(d.notifyOnly());
		assertEquals(1, d.promptMods().size());
		assertEquals(ModDiffs.State.NEW, d.promptMods().get(0).state());
		assertFalse(state.get("newmod").isPresent(), "未确认前不得写 markDone");
	}

	@Test
	void askModeDoesNotStealScreenAndFallsBackToBanner() {
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		ModInfo mod = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		Decision d = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, false, 100L);
		assertFalse(d.prompt(), "不在标题/空屏时不抢屏");
		assertTrue(d.notifyOnly());
		assertTrue(d.noticeMessage().contains("新 Mod"), d.noticeMessage());
		assertTrue(d.noticeMessage().contains("/aiml"), d.noticeMessage());
	}

	@Test
	void versionOnlyBumpsBaselineWithLightNoticeAndNoAiOrPrompt() {
		ModStateStore state = ModStateStore.inMemory();
		ModInfo v1 = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One")));
		markBaseline(state, v1, 10L);
		ModInfo v2 = TestMods.mod("m", "1.1", TestMods.ns("m", TestMods.en("k1", "One")));

		AtomicInteger cleaned = new AtomicInteger();
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state,
				(mod, eff) -> { cleaned.incrementAndGet(); return 0; }, null);
		Decision d = orch.evaluate(TestMods.scan(v2), EMPTY, AutomationMode.ASK, true, false, true, 200L);

		assertFalse(d.prompt());
		assertFalse(d.autoTranslate());
		assertEquals(1, d.versionOnlyMods().size());
		assertTrue(d.candidates().isEmpty());
		assertTrue(d.notices().stream().anyMatch(n -> n.contains("仅版本更新")), d.notices().toString());
		assertEquals(0, cleaned.get(), "仅版本变化不得触发删除清理/翻译");
		assertEquals("1.1", state.get("m").orElseThrow().version(), "版本基线应更新，避免每次启动重复轻提示");
		assertEquals(10L, state.get("m").orElseThrow().lastTranslatedAt());
	}

	@Test
	void newModAlreadyTranslatedIsSeededDoneWithoutPrompt() {
		ModStateStore state = ModStateStore.inMemory();
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state, (m, e) -> 0, null);
		ModInfo mod = TestMods.mod("pre", "1.0", TestMods.ns("pre", TestMods.jar("k1", "One", "一")));
		Decision d = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, false, false, true, 50L);
		assertFalse(d.prompt());
		assertEquals(1, d.seededDone());
		assertEquals(java.util.List.of("pre"), d.seededModIds(), "N6：客户端据此刷新缓存 diff 为无更新");
		assertTrue(state.get("pre").isPresent(), "已全译新 Mod 直接播种 markDone");
		assertEquals("1.0", state.get("pre").orElseThrow().version());
	}

	@Test
	void updatedDeletionOnlySilentlyCleansStaleAiAndMarksDone() {
		ModStateStore state = ModStateStore.inMemory();
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		markBaseline(state, old, 10L);
		ModInfo upd = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One")));
		LoadResult lr = loaded("m", Map.of(), Map.of("k1", "一", "k2", "二"));

		AtomicInteger cleanedCalls = new AtomicInteger();
		AtomicInteger removedReturned = new AtomicInteger();
		AtomicInteger publish = new AtomicInteger();
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state, (mod, eff) -> {
			cleanedCalls.incrementAndGet();
			assertEquals(List.of("k2"), eff.staleAiKeys());
			removedReturned.set(eff.staleAiKeys().size());
			return eff.staleAiKeys().size();
		}, publish::incrementAndGet);

		Decision d = orch.evaluate(TestMods.scan(upd), lr, AutomationMode.ASK, false, false, true, 300L);
		assertFalse(d.prompt(), "仅删除的更新不得弹询问");
		assertFalse(d.autoTranslate());
		assertTrue(d.candidates().isEmpty());
		assertEquals(1, cleanedCalls.get());
		assertEquals(1, removedReturned.get());
		assertEquals(1, d.removedFromAi());
		assertEquals(1, publish.get(), "清理后应触发一次资源包发布");
		assertEquals(1, d.silentCleaned().size());
		assertEquals(java.util.List.of("m"), d.cleanedModIds());
		ModStateStore.ModRecord rec = state.get("m").orElseThrow();
		assertTrue(rec.namespaces().get("m").keyHashes().keySet().contains("k1"));
		assertFalse(rec.namespaces().get("m").keyHashes().keySet().contains("k2"), "删除键后新基线不再含 k2");
		assertTrue(d.notices().stream().anyMatch(n -> n.contains("失效机译") || n.contains("仅有删除")), d.notices().toString());
	}

	@Test
	void updatedModWithAddedModifiedRemovedGoesThroughModeAndReportsStaleHuman() {
		ModStateStore state = ModStateStore.inMemory();
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m",
				TestMods.en("k1", "One"), TestMods.en("k2", "Two"), TestMods.en("oldKey", "Old")));
		markBaseline(state, old, 10L);
		ModInfo upd = TestMods.mod("m", "1.1", TestMods.ns("m",
				TestMods.en("k1", "One"), TestMods.en("k2", "Two changed"), TestMods.en("newKey", "New")));
		LoadResult lr = loaded("m",
				Map.of("k1", "一", "oldHuman", "旧人工"),
				Map.of("k1", "一-gen", "k2", "旧二-gen", "oldAi", "旧机译"));

		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state,
				(mod, eff) -> eff.staleAiKeys().size(), null);
		Decision d = orch.evaluate(TestMods.scan(upd), lr, AutomationMode.ASK, true, false, true, 400L);
		assertTrue(d.prompt());
		ModDiff item = d.promptMods().get(0);
		assertEquals(ModDiffs.State.UPDATED, item.state());
		assertEquals("+1 新增 ~1 修改 -1 删除", item.brief());
		assertEquals("1.0", item.fromVersion());
		assertEquals("1.1", item.toVersion());
		assertEquals(List.of("oldHuman"), d.staleHumanKeys(), "人工失效键只提示不删");
		assertEquals(1, d.removedFromAi(), "失效机译 oldAi 应被清理");
		assertTrue(d.notices().stream().anyMatch(n -> n.contains("人工译文")), d.notices().toString());
		assertFalse(state.get("m").orElseThrow().version().equals("1.1"), "未确认/未翻译前不更新基线版本");
	}

	@Test
	void notifyOnlyModeNeverPromptsOrAutoTranslates() {
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		ModInfo mod = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		Decision d = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.NOTIFY_ONLY, true, false, true, 10L);
		assertFalse(d.prompt(), "仅通知模式即使可弹窗也不弹");
		assertFalse(d.autoTranslate());
		assertTrue(d.notifyOnly());
		assertTrue(d.noticeMessage().contains("仅通知"), d.noticeMessage());
		assertTrue(d.autoTranslateMods().isEmpty());
	}

	@Test
	void autoTranslateStartsWhenKeyPresentAndQueueIdle() {
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		ModInfo newMod = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		Decision d = orch.evaluate(TestMods.scan(newMod), EMPTY, AutomationMode.AUTO_TRANSLATE, true, false, false, 10L);
		assertTrue(d.autoTranslate());
		assertFalse(d.prompt());
		assertEquals(1, d.autoTranslateMods().size());
		assertEquals("newmod", d.autoTranslateMods().get(0).id());

		// 同样作用于「有内容变化的旧 Mod」（P6）
		ModStateStore state = ModStateStore.inMemory();
		ModInfo old = TestMods.mod("old", "1.0", TestMods.ns("old", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		markBaseline(state, old, 5L);
		ModInfo upd = TestMods.mod("old", "1.1", TestMods.ns("old", TestMods.en("k1", "One"), TestMods.en("k2", "Two changed")));
		AutomationOrchestrator orch2 = new AutomationOrchestrator(IgnoreStore.inMemory(), state, (m, e) -> 0, null);
		Decision d2 = orch2.evaluate(TestMods.scan(upd), EMPTY, AutomationMode.AUTO_TRANSLATE, true, false, true, 10L);
		assertTrue(d2.autoTranslate());
		assertEquals("old", d2.autoTranslateMods().get(0).id());
	}

	@Test
	void autoTranslateFallsBackToNoticeWhenNoKeyOrQueueBusy() {
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		ModInfo mod = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));

		Decision noKey = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.AUTO_TRANSLATE, false, false, true, 10L);
		assertFalse(noKey.autoTranslate());
		assertTrue(noKey.notifyOnly());
		assertTrue(noKey.noticeMessage().contains("API Key"), noKey.noticeMessage());

		AutomationOrchestrator orch2 = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		Decision busy = orch2.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.AUTO_TRANSLATE, true, true, true, 10L);
		assertFalse(busy.autoTranslate());
		assertTrue(busy.notifyOnly());
		assertTrue(busy.noticeMessage().contains("正在运行"), busy.noticeMessage());
	}

	@Test
	void sameDecisionIsNotPromptedOrAutoSubmittedTwice() {
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		ModInfo mod = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		Decision first = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 10L);
		assertTrue(first.prompt());
		Decision second = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 20L);
		assertFalse(second.prompt(), "同一决策不应重复弹询问屏");
		assertFalse(second.notifyOnly());
	}

	@Test
	void sessionSkipIsMemoryOnlyAndHonoredUntilCleared() {
		ModStateStore state = ModStateStore.inMemory();
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state, (m, e) -> 0, null);
		ModInfo mod = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		orch.skipSession("newmod");
		Decision skipped = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 10L);
		assertFalse(skipped.prompt());
		assertTrue(skipped.candidates().isEmpty(), "P1 本次跳过后不再进入候选/不花钱");
		assertFalse(state.get("newmod").isPresent(), "P1 暂不处理不落盘状态档案");

		orch.clearSessionSkipped("newmod");
		Decision again = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 20L);
		assertTrue(again.prompt(), "清除跳过（取消忽略）后重新纳入");
	}

	@Test
	void ignoredModsAreExcludedFromDiffAndCleanup() {
		ModStateStore state = ModStateStore.inMemory();
		IgnoreStore ignore = IgnoreStore.inMemory();
		AutomationOrchestrator orch = new AutomationOrchestrator(ignore, state, (m, e) -> 99, null);
		ModInfo old = TestMods.mod("ign", "1.0", TestMods.ns("ign", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		markBaseline(state, old, 10L);
		ignore.permanentIgnore("ign");
		ModInfo upd = TestMods.mod("ign", "2.0", TestMods.ns("ign", TestMods.en("k1", "One"), TestMods.en("k3", "Three")));
		Decision d = orch.evaluate(TestMods.scan(upd), EMPTY, AutomationMode.AUTO_TRANSLATE, true, false, true, 20L);
		assertTrue(d.candidates().isEmpty());
		assertTrue(d.autoTranslateMods().isEmpty());
		assertFalse(d.prompt());
		assertEquals(0, d.removedFromAi(), "被忽略的 Mod 不应自动清理/翻译");
		assertEquals("1.0", state.get("ign").orElseThrow().version(), "被忽略 Mod 状态不变");

		// 取消忽略后重新可处理
		ignore.unignore("ign");
		Decision afterUnignore = orch.evaluate(TestMods.scan(upd), EMPTY, AutomationMode.ASK, true, false, true, 30L);
		assertTrue(afterUnignore.hasCandidates());
	}

	@Test
	void outdatedHumanKeysAreSurfacedAsNoticeButNeverAutoChanged() {
		ModStateStore state = ModStateStore.inMemory();
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "Hello"), TestMods.en("k2", "Bye")));
		markBaseline(state, old, 10L);
		ModInfo upd = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "Hello changed"), TestMods.en("k2", "Bye")));
		LoadResult lr = loaded("m", Map.of("k1", "你好-人工", "k2", "再见-人工"), Map.of());
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state, (m, e) -> 0, null);
		Decision d = orch.evaluate(TestMods.scan(upd), lr, AutomationMode.ASK, true, false, true, 20L);
		// 被人工译文覆盖 → 无 AI 待译 → 静默 markDone，不弹窗不调 AI
		assertFalse(d.prompt(), "所有变更键都有人工译文 → 不需要询问/翻译");
		assertEquals(List.of("k1"), d.outdatedHumanKeys());
		assertTrue(d.notices().stream().anyMatch(n -> n.contains("可能已过时")), d.notices().toString());
		assertEquals("1.0", state.get("m").orElseThrow().version());
		assertEquals(Set.of("k1", "k2"), state.get("m").orElseThrow().namespaces().get("m").keyHashes().keySet());
	}

	@Test
	void automationModeParseDefaultsToAsk() {
		assertEquals(AutomationMode.ASK, AutomationMode.parse(null));
		assertEquals(AutomationMode.ASK, AutomationMode.parse("unknown"));
		assertEquals(AutomationMode.ASK, AutomationMode.parse(""));
		assertEquals(AutomationMode.AUTO_TRANSLATE, AutomationMode.parse("auto_translate"));
		assertEquals(AutomationMode.NOTIFY_ONLY, AutomationMode.parse(" NOTIFY_ONLY "));
		assertEquals("每次询问", AutomationMode.ASK.label());
	}

	// ------------------------------------------------------------------
	// Phase 5d：R1 挂起询问不被去重吞掉 / Y1 内置排除 / Y2 全局清理 / Y5 队列忙延后
	// ------------------------------------------------------------------

	private static ModInfo builtinMod(String id, String version, NamespaceInfo... ns) {
		ModInfo base = TestMods.mod(id, version, ns);
		return new ModInfo(base.id(), base.name(), base.version(), "builtin", base.environment(), base.description(),
				base.license(), base.authors(), base.iconPath(), base.originKind(), base.containingModId(),
				base.rootPaths(), base.namespaces(), base.englishKeyCount(), base.translatedKeyCount(),
				base.untranslatedKeyCount(), base.coverage(), base.status(), base.issues());
	}

	@Test
	void deferredAskPromptIsNotConsumedByDedupeUntilActuallyDelivered() {
		// R1：先 canPromptNow=false（挂起场景），之后进标题界面 canPromptNow=true 必须仍能弹；markPromptDelivered 后才去重
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		ModInfo mod = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		Decision deferred = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, false, 10L);
		assertFalse(deferred.prompt());
		assertTrue(deferred.notifyOnly());
		assertFalse(deferred.candidates().isEmpty());

		// 尚未交付（客户端挂起中）→ 再次评估 canPromptNow=true 应能弹（旧实现因提前加入 seenDecisionIds 被去重吞掉）
		Decision delivered = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 20L);
		assertTrue(delivered.prompt(), "挂起询问不得占用去重，进入标题后应可弹出");
		assertEquals(deferred.id(), delivered.id());
		// 已弹过 → 再去重
		Decision again = orch.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 30L);
		assertFalse(again.prompt());
		assertFalse(again.notifyOnly());
		// 也可通过 markPromptDelivered 显式登记（客户端挂起补弹路径）
		AutomationOrchestrator orch2 = new AutomationOrchestrator(IgnoreStore.inMemory(), ModStateStore.inMemory(), (m, e) -> 0, null);
		Decision d1 = orch2.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, false, 10L);
		orch2.markPromptDelivered(d1.id());
		assertFalse(orch2.evaluate(TestMods.scan(mod), EMPTY, AutomationMode.ASK, true, false, true, 20L).prompt());
	}

	@Test
	void builtinModsAreExcludedFromCandidatesNoticesAndState(@TempDir java.nio.file.Path dir) {
		ModStateStore state = ModStateStore.inMemory();
		ModInfo mc = builtinMod("minecraft", "26.4", TestMods.ns("minecraft", TestMods.en("block.stone", "Stone")));
		ModInfo fabric = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state, (m, e) -> 0, null);
		Decision d = orch.evaluate(TestMods.scan(mc, fabric), EMPTY, AutomationMode.ASK, true, false, true, 10L);
		assertEquals(1, d.candidates().size(), "只应有 fabric 新 Mod，minecraft 内置不算候选");
		assertEquals("newmod", d.candidates().get(0).modId());
		assertFalse(d.notices().stream().anyMatch(n -> n.contains("minecraft")), d.notices().toString());
		assertTrue(state.get("minecraft").isEmpty(), "内置 Mod 不写状态档案");
		assertFalse(d.noticeMessage().contains("minecraft"), d.noticeMessage());
	}

	@Test
	void sharedNamespaceCleanupUsesGlobalUnionAndDoesNotDeleteOtherModKeys(@TempDir java.nio.file.Path dir) throws Exception {
		ModStateStore state = ModStateStore.inMemory();
		// 基线：moda 在 shared 有 a1、a2；modb 在 shared 有 b1（不建 modb 基线也不影响）
		ModInfo oldA = TestMods.mod("moda", "1.0", TestMods.ns("shared", TestMods.en("a1", "A1"), TestMods.en("a2", "A2")));
		markBaseline(state, oldA, 10L);
		ModInfo newA = TestMods.mod("moda", "1.0", TestMods.ns("shared", TestMods.en("a1", "A1"))); // 删 a2
		ModInfo modB = TestMods.mod("modb", "1.0", TestMods.ns("shared", TestMods.en("b1", "B1")));
		LoadResult lr = loaded("shared", Map.of(), Map.of("a1", "A译", "a2", "A2旧译", "b1", "B译"));
		AiTranslationStore store = new AiTranslationStore(dir);
		Map<String, String> ai = new LinkedHashMap<>();
		ai.put("a1", "A译");
		ai.put("a2", "A2旧译");
		ai.put("b1", "B译");
		store.mergeAndWrite("shared", ai, Map.of());

		Map<String, java.util.Set<String>> global = EffectiveTranslations.globalEnKeys(TestMods.scan(newA, modB));
		assertEquals(java.util.Set.of("a1", "b1"), global.get("shared"));
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state,
				(mod, eff) -> {
					// 验证编排器把「全局英文键并集」传给 cleaner（Y2）
					for (String ns : new String[]{"shared"}) {
						try {
							return store.retainKeys(ns, global.get(ns)).size();
						} catch (java.io.IOException e) {
							throw new RuntimeException(e);
						}
					}
					return 0;
				}, null);
		Decision d = orch.evaluate(TestMods.scan(newA, modB), lr, AutomationMode.ASK, true, false, true, 20L);
		assertEquals(1, d.removedFromAi(), "只应移除 moda 删除的 a2，不能误删 modb 的 b1");
		Map<String, String> remaining = AiTranslationStore.readExisting(dir.resolve("shared").resolve(AiTranslationStore.AI_FILE));
		assertEquals("A译", remaining.get("a1"));
		assertEquals("B译", remaining.get("b1"), "同 namespace 其他 Mod 的机译必须保留");
		assertFalse(remaining.containsKey("a2"));
		assertTrue(d.staleHumanKeys().isEmpty());
	}

	@Test
	void cleanupAndSilentArchiveAreDeferredWhileTranslationQueueIsActive(@TempDir java.nio.file.Path dir) {
		ModStateStore state = ModStateStore.inMemory();
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		markBaseline(state, old, 10L);
		ModInfo upd = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"))); // 仅删除
		LoadResult lr = loaded("m", Map.of(), Map.of("k1", "一", "k2", "二"));
		AtomicInteger cleaned = new AtomicInteger();
		AutomationOrchestrator orch = new AutomationOrchestrator(IgnoreStore.inMemory(), state,
				(mod, eff) -> { cleaned.incrementAndGet(); return 1; }, null);
		// 队列忙：不清理、不归档（不 markDone）
		Decision busy = orch.evaluate(TestMods.scan(upd), lr, AutomationMode.ASK, true, true, true, 20L);
		assertEquals(0, cleaned.get(), "翻译队列运行期间不得并发清理");
		assertEquals(0, busy.removedFromAi());
		assertTrue(busy.silentCleaned().isEmpty());
		assertTrue(busy.notices().stream().anyMatch(n -> n.contains("延后")), busy.notices().toString());
		assertEquals("1.0", state.get("m").orElseThrow().version());
		assertTrue(state.get("m").orElseThrow().namespaces().get("m").keyHashes().containsKey("k2"), "延后时基线尚未推进");

		// 队列空闲后重新评估：正常清理并归档
		Decision idle = orch.evaluate(TestMods.scan(upd), lr, AutomationMode.ASK, true, false, true, 30L);
		assertEquals(1, cleaned.get());
		assertEquals(1, idle.removedFromAi());
		assertFalse(state.get("m").orElseThrow().namespaces().get("m").keyHashes().containsKey("k2"), "清理后基线更新为不含已删键");
	}
}
