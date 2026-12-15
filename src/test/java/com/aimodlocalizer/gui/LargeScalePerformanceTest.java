package com.aimodlocalizer.gui;

import com.aimodlocalizer.pack.NamespaceTranslations;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 6b：大规模整合包性能用例（纯 Java 合成 150 Mod × 多 namespace/键）：
 * 验证 ScanAnalysis（diff + 有效翻译 + 增量规划 + 待译计数）在秒级内完成，不卡渲染线程（本身在后台线程设计）。
 */
class LargeScalePerformanceTest {

	@Test
	void analysisOf150ModIntegrationPackCompletesWithinSeconds() {
		final int modCount = 150;
		final int coreKeys = 60;
		final int addonKeys = 30;
		List<ModInfo> mods = new ArrayList<>(modCount);
		for (int i = 0; i < modCount; i++) {
			String id = "packmod" + i;
			mods.add(TestMods.mod(id, "1." + (i % 5) + ".0",
					TestMods.ns(id + "_core", entries(id + "_core", coreKeys)),
					TestMods.ns(id + "_addon", entries(id + "_addon", addonKeys))));
		}
		ScanResult scan = TestMods.scan(mods.toArray(new ModInfo[0]));

		// 输入：前 50 个 Mod 两个 ns 全部已有有效机译（应跳过、不花钱）；其余 100 个无译文（待翻 100×90=9000）
		List<NamespaceTranslations> inputs = new ArrayList<>();
		for (int i = 0; i < 50; i++) {
			String id = "packmod" + i;
			inputs.add(new NamespaceTranslations(id + "_core", Map.of(), translated(id + "_core", coreKeys)));
			inputs.add(new NamespaceTranslations(id + "_addon", Map.of(), translated(id + "_addon", addonKeys)));
		}
		LoadResult loaded = new LoadResult(inputs, List.of());

		// 基线：前 75 个 Mod 已处理（含前 50 已全译；51-74 仍待翻但内容未变 → UP_TO_DATE）
		ModStateStore state = ModStateStore.inMemory();
		for (int i = 0; i < 75; i++) {
			state.markDone(mods.get(i).id(), mods.get(i).version(), ModStateStore.snapshotsOf(mods.get(i)), 1000L + i);
		}

		long start = System.nanoTime();
		ScanAnalysis analysis = assertTimeoutPreemptively(Duration.ofSeconds(20), () ->
				ScanAnalysis.computeWith(scan, loaded, state, Map.of()));
		long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

		assertEquals(modCount, analysis.all().size());
		assertEquals(75, countState(analysis, ModDiffs.State.UP_TO_DATE), "有基线的 75 个 Mod 内容未变 -> UP_TO_DATE");
		// 前 50 全译 → 0 待译；其余 100 个 → 90 键待译
		assertEquals(100 * (coreKeys + addonKeys), analysis.plannedCount(mods, false));
		assertEquals(0, analysis.plannedCount(mods.subList(0, 50), false));
		assertEquals(300, analysis.globalEnKeys().size(), "150 Mod x 2 namespace 的全局并集");

		// 宽松计时断言：150 Mod × 2 ns × 90 键（13500 键）纯计算应在数秒内（实测通常 < 1s）
		assertTrue(elapsedMs < 8000L, "150 Mod 整合包分析耗时过长: " + elapsedMs + " ms");
	}

	@Test
	void diffAndPlannerStayFastForLargeModSet() {
		List<ModInfo> mods = new ArrayList<>();
		ModStateStore state = ModStateStore.inMemory();
		for (int i = 0; i < 150; i++) {
			ModInfo m = TestMods.mod("big" + i, "2.0.0", TestMods.ns("big" + i, entries("big" + i, 80)));
			mods.add(m);
		}
		for (int i = 0; i < 75; i++) {
			state.markDone(mods.get(i).id(), "1.0.0", ModStateStore.snapshotsOf(mods.get(i)), 10L + i);
		}
		long start = System.nanoTime();
		int planned = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
			int sum = 0;
			for (ModInfo m : mods) {
				ModDiffs.ModDiff d = ModDiffs.diff(m, state.get(m.id()).orElse(null));
				assertTrue(d.state() == ModDiffs.State.NEW || d.state() == ModDiffs.State.VERSION_ONLY);
				sum += IncrementalPlanner.plan(m, EffectiveTranslations.fromJarOnly(m), Set.of(), false).get(0).entries().size();
			}
			return sum;
		});
		long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
		assertEquals(150 * 80, planned);
		assertTrue(elapsedMs < 8000L, "150 Mod diff+规划耗时过长: " + elapsedMs + " ms");
	}

	private static int countState(ScanAnalysis analysis, ModDiffs.State state) {
		int n = 0;
		for (ScanAnalysis.ModAnalysis ma : analysis.all().values()) {
			if (ma.diff().state() == state) {
				n++;
			}
		}
		return n;
	}

	private static LanguageEntry[] entries(String prefix, int count) {
		LanguageEntry[] arr = new LanguageEntry[count];
		for (int i = 0; i < count; i++) {
			arr[i] = TestMods.en(prefix + ".key" + i, "English text " + prefix + " #" + i);
		}
		return arr;
	}

	private static Map<String, String> translated(String prefix, int count) {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i < count; i++) {
			m.put(prefix + ".key" + i, "中文译文 " + prefix + " #" + i);
		}
		return m;
	}
}
