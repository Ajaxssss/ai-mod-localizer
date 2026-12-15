package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import com.aimodlocalizer.scanner.model.TranslationStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link ScanEngine} 的排序、聚合、状态聚合、空输入测试。 */
class ScanEngineTest {

	@Test
	void emptyAndNullInputProduceEmptyResult() {
		ScanEngine engine = new ScanEngine();
		for (ScanResult r : List.of(engine.scan(List.of()), engine.scan(null))) {
			assertEquals(0, r.modCount());
			assertTrue(r.mods().isEmpty());
			assertEquals(0, r.modsWithLanguage());
			assertEquals(0, r.namespaceCount());
			assertEquals(0, r.totalEnglishKeys());
			assertEquals(0, r.totalTranslatedKeys());
			assertEquals(0, r.totalUntranslatedKeys());
			assertEquals(0.0, r.overallCoverage(), 1e-9);
			assertTrue(r.allIssues().isEmpty());
			assertTrue(r.durationMillis() >= 0);
		}
	}

	@Test
	void sortsModsByIdAndModsWithoutLanguageFilesAreNoLanguageFiles(@TempDir Path tmp) throws IOException {
		Path a = Files.createDirectories(tmp.resolve("a"));
		Path b = Files.createDirectories(tmp.resolve("b"));
		Path c = Files.createDirectories(tmp.resolve("c"));
		ScanResult r = new ScanEngine().scan(List.of(
				TestFixtures.mod("zeta", a),
				TestFixtures.mod("alpha", b),
				TestFixtures.mod("middle", c)));
		assertEquals(3, r.modCount());
		assertEquals(List.of("alpha", "middle", "zeta"), r.mods().stream().map(ModInfo::id).toList());
		for (ModInfo m : r.mods()) {
			assertTrue(m.namespaces().isEmpty());
			assertEquals(0, m.englishKeyCount());
			assertEquals(0.0, m.coverage(), 1e-9);
			assertEquals(TranslationStatus.NO_LANGUAGE_FILES, m.status());
			assertTrue(m.issues().isEmpty());
		}
		assertEquals(0, r.modsWithLanguage());
		assertEquals(0, r.namespaceCount());
		assertEquals(0, r.totalEnglishKeys());
		assertEquals(0.0, r.overallCoverage(), 1e-9);
		assertTrue(r.allIssues().isEmpty());
	}

	@Test
	void aggregatesAcrossNamespacesOfOneMod(@TempDir Path tmp) {
		Path root = tmp.resolve("multi");
		// complete_ns：en 2 / translated 2
		TestFixtures.write(root, "assets/complete_ns/lang/en_us.json", "{\"a\":\"A\",\"b\":\"B\"}");
		TestFixtures.write(root, "assets/complete_ns/lang/zh_cn.json", "{\"a\":\"甲\",\"b\":\"乙\"}");
		// empty_ns：en 2 / translated 0（zh 缺失）
		TestFixtures.write(root, "assets/empty_ns/lang/en_us.json", "{\"c\":\"C\",\"d\":\"D\"}");

		ScanResult r = new ScanEngine().scan(List.of(TestFixtures.mod("multi", root)));
		assertEquals(1, r.modCount());
		assertEquals(1, r.modsWithLanguage());
		assertEquals(2, r.namespaceCount());

		ModInfo m = r.mods().get(0);
		assertEquals(List.of("complete_ns", "empty_ns"), m.namespaces().stream().map(NamespaceInfo::namespace).toList());
		assertEquals(4, m.englishKeyCount());
		assertEquals(2, m.translatedKeyCount());
		assertEquals(2, m.untranslatedKeyCount());
		assertEquals(0.5, m.coverage(), 1e-9);
		assertEquals(TranslationStatus.PARTIAL, m.status());
		assertTrue(m.issues().isEmpty());

		assertEquals(4, r.totalEnglishKeys());
		assertEquals(2, r.totalTranslatedKeys());
		assertEquals(2, r.totalUntranslatedKeys());
		assertEquals(0.5, r.overallCoverage(), 1e-9);
		assertTrue(r.allIssues().isEmpty());
	}

	@Test
	void aggregatesStatusByDocumentedRules() {
		NamespaceInfo complete = TestFixtures.namespace(TranslationStatus.COMPLETE, 2, 2);
		NamespaceInfo partial = TestFixtures.namespace(TranslationStatus.PARTIAL, 2, 1);
		NamespaceInfo untranslated = TestFixtures.namespace(TranslationStatus.UNTRANSLATED, 2, 0);
		NamespaceInfo noEnglish = TestFixtures.namespace(TranslationStatus.NO_ENGLISH, 0, 0);
		NamespaceInfo noFiles = TestFixtures.namespace(TranslationStatus.NO_LANGUAGE_FILES, 0, 0);

		// 无 namespace → NO_LANGUAGE_FILES
		assertEquals(TranslationStatus.NO_LANGUAGE_FILES, ScanEngine.aggregateStatus(List.of()));
		assertEquals(TranslationStatus.NO_LANGUAGE_FILES, ScanEngine.aggregateStatus(null));
		// 全部 COMPLETE → COMPLETE
		assertEquals(TranslationStatus.COMPLETE, ScanEngine.aggregateStatus(List.of(complete, complete)));
		// 全部无英文 → NO_ENGLISH
		assertEquals(TranslationStatus.NO_ENGLISH, ScanEngine.aggregateStatus(List.of(noEnglish, noEnglish)));
		assertEquals(TranslationStatus.NO_ENGLISH, ScanEngine.aggregateStatus(List.of(noEnglish, noFiles)));
		// 有英文但 translated == 0 → UNTRANSLATED
		assertEquals(TranslationStatus.UNTRANSLATED, ScanEngine.aggregateStatus(List.of(untranslated)));
		assertEquals(TranslationStatus.UNTRANSLATED, ScanEngine.aggregateStatus(List.of(untranslated, noEnglish)));
		// 其余 → PARTIAL
		assertEquals(TranslationStatus.PARTIAL, ScanEngine.aggregateStatus(List.of(complete, untranslated)));
		assertEquals(TranslationStatus.PARTIAL, ScanEngine.aggregateStatus(List.of(complete, partial)));
		assertEquals(TranslationStatus.PARTIAL, ScanEngine.aggregateStatus(List.of(complete, noEnglish)));
		assertEquals(TranslationStatus.PARTIAL, ScanEngine.aggregateStatus(List.of(partial, noEnglish)));
		assertEquals(TranslationStatus.PARTIAL, ScanEngine.aggregateStatus(List.of(complete, noFiles)));
	}

	@Test
	void modLevelNoEnglishWhenAllNamespacesLackEnglish(@TempDir Path tmp) {
		Path root = tmp.resolve("zhonly");
		TestFixtures.write(root, "assets/a/lang/zh_cn.json", "{\"k\":\"值\"}");
		TestFixtures.write(root, "assets/b/lang/zh_cn.json", "{\"k2\":\"值2\"}");

		ScanResult r = new ScanEngine().scan(List.of(TestFixtures.mod("zh_only_mod", root)));
		ModInfo m = r.mods().get(0);
		assertEquals(2, m.namespaces().size());
		assertEquals(0, m.englishKeyCount());
		assertEquals(0, m.translatedKeyCount());
		assertEquals(0, m.untranslatedKeyCount());
		assertEquals(0.0, m.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, m.status());
		assertEquals(1, r.modsWithLanguage());
		assertEquals(2, r.namespaceCount());
		assertEquals(0, r.totalEnglishKeys());
		assertEquals(0.0, r.overallCoverage(), 1e-9);
	}

	@Test
	void allNamespacesCompleteGivesCompleteMod(@TempDir Path tmp) {
		Path root = tmp.resolve("allcomplete");
		TestFixtures.write(root, "assets/one/lang/en_us.json", "{\"a\":\"A\"}");
		TestFixtures.write(root, "assets/one/lang/zh_cn.json", "{\"a\":\"甲\"}");
		TestFixtures.write(root, "assets/two/lang/en_us.json", "{\"b\":\"B\"}");
		TestFixtures.write(root, "assets/two/lang/zh_cn.json", "{\"b\":\"乙\"}");

		ScanResult r = new ScanEngine().scan(List.of(TestFixtures.mod("all_ok", root)));
		ModInfo m = r.mods().get(0);
		assertEquals(TranslationStatus.COMPLETE, m.status());
		assertEquals(2, m.englishKeyCount());
		assertEquals(2, m.translatedKeyCount());
		assertEquals(0, m.untranslatedKeyCount());
		assertEquals(1.0, m.coverage(), 1e-9);
	}

	@Test
	void nullEntriesInInputListAreIgnoredAndNullModInputIsSafe(@TempDir Path tmp) throws IOException {
		Path dir = Files.createDirectories(tmp.resolve("dir"));
		java.util.ArrayList<com.aimodlocalizer.scanner.model.ModInput> inputs = new java.util.ArrayList<>();
		inputs.add(null);
		inputs.add(TestFixtures.mod("one", dir));
		inputs.add(null);
		ScanResult r = new ScanEngine().scan(inputs);
		assertEquals(1, r.modCount());
		assertEquals("one", r.mods().get(0).id());
	}
}
