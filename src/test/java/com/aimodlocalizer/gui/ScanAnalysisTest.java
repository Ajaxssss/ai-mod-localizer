package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.EffectiveTranslations.ModEffective;
import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.pack.NamespaceTranslations;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 5d（Y1/Y2/Y3/Y4）：后台预计算 {@link ScanAnalysis}：内置/受保护命名空间排除、共享 namespace 全局并集、
 * 机译元数据 sidecar 判定 modified 是否仍需重译、planned 计数。
 */
class ScanAnalysisTest {

	private static LoadResult loaded(String ns, Map<String, String> human, Map<String, String> gen) {
		return new LoadResult(List.of(new NamespaceTranslations(ns, human, gen)), List.of());
	}

	private static ModInfo builtin(String id, String version, NamespaceInfo... ns) {
		ModInfo base = TestMods.mod(id, version, ns);
		return new ModInfo(base.id(), base.name(), base.version(), "builtin", base.environment(), base.description(),
				base.license(), base.authors(), base.iconPath(), base.originKind(), base.containingModId(),
				base.rootPaths(), base.namespaces(), base.englishKeyCount(), base.translatedKeyCount(),
				base.untranslatedKeyCount(), base.coverage(), base.status(), base.issues());
	}

	@Test
	void builtinModsAndProtectedNamespacesAreNeverPlanned() {
		ModInfo mc = builtin("minecraft", "26.4", TestMods.ns("minecraft", TestMods.en("block.stone", "Stone")));
		ModInfo custom = TestMods.mod("mymod", "1.0",
				TestMods.ns("minecraft", TestMods.en("block.custom", "Custom")),
				TestMods.ns("mymod", TestMods.en("item.x", "X")));
		ScanAnalysis a = ScanAnalysis.computeWith(TestMods.scan(mc, custom), new LoadResult(List.of(), List.of()), null, null);
		assertEquals(0, a.of("minecraft").plannedNormal(), "内置 Mod 不参与自动翻译");
		assertEquals(0, a.of("minecraft").plannedForce());
		assertEquals(1, a.of("mymod").plannedNormal(), "仅 mymod 命名空间可译；minecraft 命名空间受保护跳过");
		assertEquals(1, a.plannedCount(List.of(mc, custom), false));

		ModInfo idOnly = TestMods.mod("java", "1.0", TestMods.ns("java", TestMods.en("k", "v")));
		assertEquals(0, ScanAnalysis.computeWith(TestMods.scan(idOnly), null, null, null).of("java").plannedNormal(),
				"id 命中内置列表（java/fabricloader/minecraft）即使 metadataType 缺失也不翻");
	}

	@Test
	void sharedNamespaceStaleAiJudgedByGlobalUnionNotPerMod() {
		ModInfo modA = TestMods.mod("moda", "1.0", TestMods.ns("shared", TestMods.en("a1", "A1")));
		ModInfo modB = TestMods.mod("modb", "1.0", TestMods.ns("shared", TestMods.en("b1", "B1")));
		LoadResult lr = loaded("shared", Map.of(), Map.of("b1", "B译", "a1", "A译", "oldkey", "旧译"));
		Map<String, ModEffective> effs = EffectiveTranslations.forScan(TestMods.scan(modA, modB), lr, null);
		// 对 modA 来说 b1 属于「同 namespace 其他 Mod 的英文键」，不得被判成失效机译（Y2）
		assertEquals(List.of("oldkey"), effs.get("moda").staleAiKeys(), "stale 应只含真正不在全局英文键并集里的 oldkey");
		assertEquals(List.of("oldkey"), effs.get("modb").staleAiKeys());
		assertEquals(Set.of("a1", "b1"), EffectiveTranslations.globalEnKeys(TestMods.scan(modA, modB)).get("shared"));
	}

	@Test
	void modifiedKeysAlreadyTranslatedForCurrentEnglishAreNotPlannedAgain(@TempDir Path dir) throws Exception {
		// 基线：旧英文 One/Two；当前：One-new/Two-new（两键均 modified）
		ModInfo oldMod = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		ModStateStore state = ModStateStore.inMemory();
		state.markDone("m", "1.0", ModStateStore.snapshotsOf(oldMod), 10L);
		ModInfo newMod = TestMods.mod("m", "1.1", TestMods.ns("m", TestMods.en("k1", "One new"), TestMods.en("k2", "Two new")));

		// 模拟历史：旧版机译（k1/k2 均为旧英文译文的 meta）
		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("m", Map.of("k1", "旧一", "k2", "旧二"),
				Map.of("k1", com.aimodlocalizer.ai.TranslationCache.sourceHash("One"),
						"k2", com.aimodlocalizer.ai.TranslationCache.sourceHash("Two")));
		// 上一次运行：k1 已按当前英文重新翻译成功（写新译文 + 当前英文哈希 meta），k2 失败（旧机译与旧 meta 原样保留）
		store.mergeAndWrite("m", Map.of("k1", "新一"),
				Map.of("k1", com.aimodlocalizer.ai.TranslationCache.sourceHash("One new")));
		assertEquals(com.aimodlocalizer.ai.TranslationCache.sourceHash("One new"), store.readSourceHashes("m").get("k1"));
		assertEquals(com.aimodlocalizer.ai.TranslationCache.sourceHash("Two"), store.readSourceHashes("m").get("k2"),
				"未在本次写入的键保留旧 meta 哈希");

		ScanAnalysis analysis = ScanAnalysis.compute(TestMods.scan(newMod), dir, state);
		assertEquals(1, analysis.of("m").plannedNormal(), "只应重试 k2：k1 已有对应当前英文的机译（meta 哈希匹配）");
	}

	@Test
	void plannedCountReadsCachedAnalysisForForceAndNormal(@TempDir Path dir) throws Exception {
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("m",
				TestMods.jar("k1", "Apple", "苹果"), TestMods.en("k2", "Banana")));
		LoadResult lr = loaded("m", Map.of(), Map.of("k2", "香蕉"));
		ScanAnalysis a = ScanAnalysis.computeWith(TestMods.scan(mod), lr, null, null);
		assertEquals(0, a.plannedCount(List.of(mod), false), "k1 jar 保护 + k2 已有有效机译");
		assertEquals(1, a.plannedCount(List.of(mod), true), "force 收 k2（非 jar 保护），k1 jar 保护仍排除");
	}

	@Test
	void outdatedAndStaleKeysAreInAnalysis() {
		ModStateStore state = ModStateStore.inMemory();
		ModInfo oldMod = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "Hello"), TestMods.en("k2", "Bye")));
		state.markDone("m", "1.0", ModStateStore.snapshotsOf(oldMod), 10L);
		ModInfo newMod = TestMods.mod("m", "1.1", TestMods.ns("m", TestMods.en("k1", "Hello changed"), TestMods.en("k2", "Bye")));
		LoadResult lr = loaded("m", Map.of("k1", "你好-人工", "k2", "再见-人工"), Map.of("deadAi", "旧机译"));
		ScanAnalysis a = ScanAnalysis.computeWith(TestMods.scan(newMod), lr, state, null);
		assertTrue(a.of("m").effective().outdatedHumanKeys().contains("k1"));
		assertEquals(List.of("deadAi"), a.of("m").effective().staleAiKeys());
		ModRecord rec = state.get("m").orElseThrow();
		assertEquals("1.0", rec.version());
	}

	@Test
	void withModsDoneRefreshesSeededModDiffToUpToDateForCurrentUi() {
		// N6：首启播种 markDone 后，当次缓存 diff 应刷成「无更新」（不重扫），其他 Mod 不受影响
		ModInfo pre = TestMods.mod("pre", "1.0", TestMods.ns("pre", TestMods.jar("k1", "One", "一")));
		ModInfo pending = TestMods.mod("newmod", "1.0", TestMods.ns("newmod", TestMods.en("k1", "One")));
		ScanAnalysis a = ScanAnalysis.computeWith(TestMods.scan(pre, pending), new LoadResult(List.of(), List.of()), null, null);
		assertEquals(ModDiffs.State.NEW, a.diff(pre).state());
		assertEquals(ModDiffs.State.NEW, a.diff(pending).state());

		ScanAnalysis b = a.withModsDone(List.of("pre"));
		assertEquals(ModDiffs.State.UP_TO_DATE, b.diff(pre).state(), "播种后当次列表应显示无更新");
		assertEquals(0, b.of("pre").plannedNormal());
		assertTrue(b.withModsDone(List.of()) == b, "无入参返回原实例");
		assertEquals(ModDiffs.State.NEW, b.diff(pending).state(), "未播种的其他 Mod 不受影响");
		assertEquals(a.all().size(), b.all().size());
	}
}
