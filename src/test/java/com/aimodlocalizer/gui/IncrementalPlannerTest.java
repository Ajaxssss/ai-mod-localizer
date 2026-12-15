package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.EffectiveTranslations.ModEffective;
import com.aimodlocalizer.pack.NamespaceTranslations;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import com.aimodlocalizer.scanner.model.ModInfo;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M4/P8：增量规划只收 pendingKeys ∪ modifiedKeys（force 收全部非保护键），排除人工/jar 受保护键。 */
class IncrementalPlannerTest {

	private static ModInfo sample() {
		return TestMods.mod("m", "1.0", TestMods.ns("ns",
				TestMods.jar("k1", "Apple", "苹果-jar"),   // jar 受保护
				TestMods.en("k2", "Banana"),                // 有旧机译但英文被改（modified）
				TestMods.en("k3", "Cat"),                   // 未译（pending）
				TestMods.en("k4", "Dog"),                   // 有有效机译且未修改（跳过）
				TestMods.en("k5", "Egg"),                   // 有人工译文（受保护）
				TestMods.en("k6", "Fox")));                 // 未译（pending）
	}

	private static LoadResult loaded() {
		return new LoadResult(List.of(new NamespaceTranslations("ns",
				Map.of("k5", "蛋-人工"),
				Map.of("k2", "香蕉-旧机译", "k4", "狗-机译"))), List.of());
	}

	@Test
	void incrementalPlanOnlyIncludesPendingAndModifiedKeys() {
		ModInfo mod = sample();
		ModEffective eff = EffectiveTranslations.forMod(mod, loaded(), null);
		List<TranslationCoordinator.NamespaceJob> jobs = IncrementalPlanner.plan(mod, eff, Set.of("k2", "k1", "k5"), false);
		assertEquals(1, jobs.size());
		TranslationCoordinator.NamespaceJob job = jobs.get(0);
		assertEquals("ns", job.namespace());
		List<String> keys = new ArrayList<>(job.entries().keySet());
		// k2 modified（即使旧机译存在也要重译）；k3/k6 pending；k1 jar 保护、k5 人工保护、k4 未变有效机译 → 跳过
		assertEquals(List.of("k2", "k3", "k6"), keys);
		assertEquals("Banana", job.entries().get("k2"));
	}

	@Test
	void forcePlanTakesAllNonProtectedKeys() {
		ModInfo mod = sample();
		ModEffective eff = EffectiveTranslations.forMod(mod, loaded(), null);
		List<TranslationCoordinator.NamespaceJob> jobs = IncrementalPlanner.plan(mod, eff, Set.of(), true);
		List<String> keys = new ArrayList<>(jobs.get(0).entries().keySet());
		assertEquals(List.of("k2", "k3", "k4", "k6"), keys, "force 不含 jar 保护 k1 与人工保护 k5，含有效机译 k4");
	}

	@Test
	void humanTranslationProtectionAppliesEvenWhenEnglishModified() {
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("ns", TestMods.en("k1", "Hello new")));
		LoadResult lr = new LoadResult(List.of(new NamespaceTranslations("ns", Map.of("k1", "你好-人工"), Map.of())), List.of());
		ModEffective eff = EffectiveTranslations.forMod(mod, lr, null);
		assertTrue(IncrementalPlanner.plan(mod, eff, Set.of("k1"), false).isEmpty(), "人工译文键永不进入 AI 请求");
		assertTrue(IncrementalPlanner.plan(mod, eff, Set.of("k1"), true).isEmpty());
	}

	@Test
	void emptyWhenNothingPendingOrModified() {
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("ns", TestMods.jar("k1", "A", "甲"), TestMods.en("k2", "B")));
		LoadResult lr = new LoadResult(List.of(new NamespaceTranslations("ns", Map.of(), Map.of("k2", "乙"))), List.of());
		ModEffective eff = EffectiveTranslations.forMod(mod, lr, null);
		assertTrue(IncrementalPlanner.plan(mod, eff, Set.of(), false).isEmpty());
	}

	@Test
	void multipleNamespacesPlannedSeparatelyAndEmptySkipped() {
		ModInfo mod = TestMods.mod("m", "1.0",
				TestMods.ns("alpha", TestMods.en("a1", "A")),
				TestMods.ns("beta", TestMods.jar("b1", "B", "乙")),
				TestMods.ns("gamma", TestMods.en("g1", "G")));
		LoadResult lr = new LoadResult(List.of(new NamespaceTranslations("gamma", Map.of("g1", "吉"), Map.of())), List.of());
		ModEffective eff = EffectiveTranslations.forMod(mod, lr, null);
		List<TranslationCoordinator.NamespaceJob> jobs = IncrementalPlanner.plan(mod, eff, Set.of(), false);
		assertEquals(1, jobs.size());
		assertEquals("alpha", jobs.get(0).namespace());
		assertEquals(List.of("a1"), new ArrayList<>(jobs.get(0).entries().keySet()));
	}

	@Test
	void builtinModAndMinecraftNamespaceAreNeverPlanned() {
		ModInfo mc = TestMods.mod("minecraft", "26.4", TestMods.ns("minecraft", TestMods.en("block.stone", "Stone")));
		assertTrue(IncrementalPlanner.plan(mc, EffectiveTranslations.fromJarOnly(mc), Set.of(), false).isEmpty());
		assertTrue(IncrementalPlanner.plan(mc, EffectiveTranslations.fromJarOnly(mc), Set.of(), true).isEmpty());
		ModInfo mod = TestMods.mod("m", "1.0",
				TestMods.ns("minecraft", TestMods.en("block.custom", "Custom")),
				TestMods.ns("m", TestMods.en("item.x", "X")));
		List<TranslationCoordinator.NamespaceJob> jobs = IncrementalPlanner.plan(mod, EffectiveTranslations.fromJarOnly(mod), true);
		assertEquals(1, jobs.size());
		assertEquals("m", jobs.get(0).namespace());
	}

	@Test
	void modifiedKeyAlreadyTranslatedForCurrentEnglishIsSkippedUsingMetaHashes() {
		// 基线与当前英文：k1 英文变了但 meta 证明已有对应当前英文的机译 → 跳过；k2 英文变了但 meta 是旧英文 → 重译
		ModInfo oldMod = TestMods.mod("m", "1.0", TestMods.ns("ns", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		ModInfo newMod = TestMods.mod("m", "1.1", TestMods.ns("ns", TestMods.en("k1", "One!"), TestMods.en("k2", "Two!")));
		LoadResult lr = new LoadResult(List.of(new NamespaceTranslations("ns", Map.of(),
				Map.of("k1", "新一", "k2", "旧二"))), List.of());
		ModEffective eff = EffectiveTranslations.forMod(newMod, lr, null);
		java.util.Map<String, String> meta = new java.util.HashMap<>();
		meta.put("k1", com.aimodlocalizer.ai.TranslationCache.sourceHash("One!"));
		meta.put("k2", com.aimodlocalizer.ai.TranslationCache.sourceHash("Two"));
		List<TranslationCoordinator.NamespaceJob> jobs = IncrementalPlanner.plan(newMod, eff, Set.of("k1", "k2"), false,
				Map.of("ns", meta));
		assertEquals(List.of("k2"), new ArrayList<>(jobs.get(0).entries().keySet()),
				"k1 已有对应当前英文的机译（meta 匹配）不再重复请求；k2 meta 不匹配仍需重译");
		// meta 缺失（旧数据）→ 保守重译一次
		List<TranslationCoordinator.NamespaceJob> jobsNoMeta = IncrementalPlanner.plan(newMod, eff, Set.of("k1", "k2"), false,
				Map.of("ns", Map.of("k2", meta.get("k2"))));
		assertEquals(List.of("k1", "k2"), new ArrayList<>(jobsNoMeta.get(0).entries().keySet()));
	}

	@Test
	void modifiedKeyRecheckDoesNotSkipBaselineMismatchedMetaForManualEnglishChange() {
		// k1 的 meta 哈希对应当前英文，但英文后来又变了（mismatch）→ 必须重译
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("ns", TestMods.en("k1", "Newest")));
		LoadResult lr = new LoadResult(List.of(new NamespaceTranslations("ns", Map.of(), Map.of("k1", "旧机译"))), List.of());
		ModEffective eff = EffectiveTranslations.forMod(mod, lr, null);
		List<TranslationCoordinator.NamespaceJob> jobs = IncrementalPlanner.plan(mod, eff, Set.of("k1"), false,
				Map.of("ns", Map.of("k1", com.aimodlocalizer.ai.TranslationCache.sourceHash("Oldest"))));
		assertEquals(List.of("k1"), new ArrayList<>(jobs.get(0).entries().keySet()));
	}
}
