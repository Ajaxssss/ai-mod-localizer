package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.EffectiveTranslations.ModEffective;
import com.aimodlocalizer.gui.EffectiveTranslations.NsEffective;
import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.pack.NamespaceTranslations;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import com.aimodlocalizer.scanner.model.ModInfo;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 5 有效翻译口径：人工 zh_cn.json > jar zh_cn > 机译 zh_cn.ai.json；待译/失效/过时判定。 */
class EffectiveTranslationsTest {

	private static Map<String, String> map(String... kv) {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < kv.length; i += 2) {
			m.put(kv[i], kv[i + 1]);
		}
		return m;
	}

	private static LoadResult loaded(String ns, Map<String, String> human, Map<String, String> generated) {
		return new LoadResult(List.of(new NamespaceTranslations(ns, human, generated)), List.of());
	}

	@Test
	void effectivePriorityHumanThenJarThenGenerated() {
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("ns",
				TestMods.jar("k1", "Apple", "苹果-jar"),
				TestMods.jar("k2", "Banana", "香蕉-jar"),
				TestMods.en("k3", "Cat"),
				TestMods.en("k4", "Dog"),
				TestMods.en("k5", "Egg")));
		LoadResult lr = loaded("ns",
				map("k1", "苹果-human", "k4", "狗-human", "k3", "  "), // k3 人工空白 = 无效
				map("k1", "苹果-gen", "k2", "香蕉-gen", "k3", "猫-gen", "k5", "Egg")); // k5 与英文相同 = 无效

		ModEffective eff = EffectiveTranslations.forMod(mod, lr, null);
		NsEffective ns = eff.namespaces().get("ns");
		assertEquals("苹果-human", ns.effective().get("k1"), "人工最高优先");
		assertEquals("香蕉-jar", ns.effective().get("k2"), "人工无效时 jar 优先于机译");
		assertEquals("猫-gen", ns.effective().get("k3"), "机译可补未译键");
		assertEquals("狗-human", ns.effective().get("k4"), "人工译文有效");
		assertFalse(ns.effective().containsKey("k5"), "机译与英文相同视为无效");
		assertEquals(List.of("k5"), ns.pendingKeys());
		assertEquals(5, ns.englishKeyCount());
		assertEquals(4, ns.translatedKeyCount());
		assertEquals(0.8, ns.coverage(), 1e-9);
		assertEquals(Set.of("k1", "k2", "k4"), ns.humanProtectedKeys(), "人工有效键 + jar 有效键都受保护");
		assertEquals(5, eff.englishKeyCount());
		assertEquals(4, eff.translatedKeyCount());
		assertEquals(List.of("k5"), eff.pendingKeys());
		assertEquals(1, eff.pendingCount());
		assertFalse(eff.fullyTranslated());
	}

	@Test
	void staleAiAndStaleHumanKeysAreReportedWhenEnglishKeyDeleted() {
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("ns", TestMods.en("k1", "One")));
		LoadResult lr = loaded("ns", map("k1", "一", "oldHuman", "旧人工"), map("k1", "一-gen", "oldAi", "旧机译", "oldAi2", "旧机译2"));
		ModEffective eff = EffectiveTranslations.forMod(mod, lr, null);
		assertEquals(List.of("oldAi", "oldAi2"), eff.staleAiKeys(), "英文已删除的机译键（删除清理目标）");
		assertEquals(List.of("oldHuman"), eff.staleHumanKeys(), "英文已删除的人工键（只提示不删）");
		assertTrue(eff.pendingKeys().isEmpty());
	}

	@Test
	void outdatedHumanKeysFlaggedWhenEnglishChangedVersusBaseline() {
		ModInfo oldMod = TestMods.mod("m", "1.0", TestMods.ns("ns", TestMods.en("k1", "Hello"), TestMods.en("k2", "Bye")));
		ModRecord baseline = new ModRecord("1.0", 1L, 1L, ModStateStore.snapshotsOf(oldMod));
		ModInfo newMod = TestMods.mod("m", "1.1", TestMods.ns("ns", TestMods.en("k1", "Hello updated"), TestMods.en("k2", "Bye")));
		LoadResult lr = loaded("ns", map("k1", "你好-人工", "k2", "再见-人工"), Map.of());

		ModEffective eff = EffectiveTranslations.forMod(newMod, lr, baseline);
		assertEquals(List.of("k1"), eff.outdatedHumanKeys(), "英文变更但人工译文保留 → 可能过时提示");
		assertEquals("你好-人工", eff.namespaces().get("ns").effective().get("k1"), "人工译文绝不被自动覆盖");
		assertTrue(eff.pendingKeys().isEmpty(), "人工译文仍算有效已译");
		assertEquals(1, eff.outdatedHumanKeys().size());
		// 无基线（NEW）时不报过时
		assertTrue(EffectiveTranslations.forMod(newMod, lr, null).outdatedHumanKeys().isEmpty());
	}

	@Test
	void multiNamespaceAggregatesCountsAndPendingKeys() {
		ModInfo mod = TestMods.mod("m", "1.0",
				TestMods.ns("a", TestMods.en("a1", "A1"), TestMods.en("a2", "A2")),
				TestMods.ns("b", TestMods.en("b1", "B1")));
		LoadResult lr = new LoadResult(List.of(
				new NamespaceTranslations("a", Map.of("a1", "甲一"), Map.of()),
				new NamespaceTranslations("b", Map.of(), Map.of("b1", "乙一"))), List.of());
		ModEffective eff = EffectiveTranslations.forMod(mod, lr, null);
		assertEquals(2, eff.namespaces().size());
		assertEquals(3, eff.englishKeyCount());
		assertEquals(2, eff.translatedKeyCount());
		assertEquals(List.of("a2"), eff.pendingKeys());
		assertEquals(2.0 / 3.0, eff.coverage(), 1e-9);
	}

	@Test
	void sharedNamespaceGlobalKeysPreventFalseStaleAcrossMods() {
		ModInfo a = TestMods.mod("moda", "1.0", TestMods.ns("shared", TestMods.en("a1", "A1")));
		ModInfo b = TestMods.mod("modb", "1.0", TestMods.ns("shared", TestMods.en("b1", "B1")));
		LoadResult lr = loaded("shared", Map.of(), Map.of("b1", "B译"));
		// 单 Mod 口径（旧行为）会把 b1 误判为 stale；全局口径（forScan）不会
		assertEquals(List.of("b1"), EffectiveTranslations.forMod(a, lr, null, null).staleAiKeys());
		assertTrue(EffectiveTranslations.forScan(TestMods.scan(a, b), lr, null).get("moda").staleAiKeys().isEmpty(),
				"多 Mod 共用 namespace：b1 属于 modb 的英文键，不得对 moda 误报 stale");
	}
}
