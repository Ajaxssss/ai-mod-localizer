package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.LanguageExtractor.ExtractionResult;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ModInput;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanIssue;
import com.aimodlocalizer.scanner.model.ScanResult;
import com.aimodlocalizer.scanner.model.TranslationStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link LanguageExtractor} 与单 Mod 失败隔离（ScanEngine）测试，夹具全部在 @TempDir 中现场生成。 */
class LanguageExtractorTest {

	private final LanguageExtractor extractor = new LanguageExtractor();

	// ------------------------------------------------------------------
	// ① 多 namespace 目录夹具
	// ------------------------------------------------------------------

	@Test
	void scansAllNamespacesInDirectoryRoot(@TempDir Path tmp) {
		Path root = tmp.resolve("dev-resources");
		TestFixtures.write(root, "assets/alpha/lang/en_us.json", "{\"greeting\":\"Hello\",\"farewell\":\"Goodbye\"}");
		TestFixtures.write(root, "assets/alpha/lang/zh_cn.json", "{\"greeting\":\"你好\",\"farewell\":\"再见\"}");
		// beta：4 个键，其中 1 已译(title)、1 缺键(gone)、1 空串(msg)、1 与英文相同(same)
		TestFixtures.write(root, "assets/beta/lang/en_us.json",
				"{\"title\":\"Beta\",\"msg\":\"Message\",\"same\":\"Same\",\"gone\":\"Gone\"}");
		TestFixtures.write(root, "assets/beta/lang/zh_cn.json", "{\"title\":\"贝塔\",\"msg\":\"\",\"same\":\"Same\"}");
		// 只有贴图的命名空间不应被当作语言命名空间
		TestFixtures.write(root, "assets/gamma/textures/block.txt", "not a lang file");
		TestFixtures.write(root, "assets/alpha/sounds.json", "{}");

		ExtractionResult result = extractor.extract(TestFixtures.mod("fixture", root));
		assertTrue(result.issues().isEmpty(), () -> "unexpected issues: " + result.issues());
		assertEquals(List.of("alpha", "beta"), result.namespaces().stream().map(NamespaceInfo::namespace).toList());

		NamespaceInfo alpha = result.namespaces().get(0);
		assertTrue(alpha.hasEnglishFile());
		assertTrue(alpha.hasChineseFile());
		assertEquals(2, alpha.englishKeyCount());
		assertEquals(2, alpha.translatedKeyCount());
		assertEquals(0, alpha.untranslatedKeyCount());
		assertEquals(0, alpha.missingKeyCount());
		assertEquals(0, alpha.emptyKeyCount());
		assertEquals(0, alpha.sameAsEnglishKeyCount());
		assertEquals(0, alpha.extraChineseKeyCount());
		assertEquals(1.0, alpha.coverage(), 1e-9);
		assertEquals(TranslationStatus.COMPLETE, alpha.status());
		assertEquals(List.of("farewell", "greeting"), alpha.entries().stream().map(LanguageEntry::key).toList());
		assertEquals("Goodbye", alpha.entries().get(0).englishValue());
		assertEquals("再见", alpha.entries().get(0).chineseValue());
		assertTrue(alpha.entries().get(0).translated());
		assertEquals("Hello", alpha.entries().get(1).englishValue());
		assertEquals("你好", alpha.entries().get(1).chineseValue());
		assertTrue(alpha.entries().get(1).translated());

		NamespaceInfo beta = result.namespaces().get(1);
		assertTrue(beta.hasEnglishFile());
		assertTrue(beta.hasChineseFile());
		assertEquals(4, beta.englishKeyCount());
		assertEquals(1, beta.translatedKeyCount());
		assertEquals(3, beta.untranslatedKeyCount());
		assertEquals(1, beta.missingKeyCount());
		assertEquals(1, beta.emptyKeyCount());
		assertEquals(1, beta.sameAsEnglishKeyCount());
		assertEquals(0, beta.extraChineseKeyCount());
		assertEquals(0.25, beta.coverage(), 1e-9);
		assertEquals(TranslationStatus.PARTIAL, beta.status());
		assertEquals(List.of("gone", "msg", "same", "title"), beta.entries().stream().map(LanguageEntry::key).toList());
		assertEquals("Gone", beta.entries().get(0).englishValue());
		assertNull(beta.entries().get(0).chineseValue());
		assertFalse(beta.entries().get(0).translated());
		assertEquals("", beta.entries().get(1).chineseValue());
		assertFalse(beta.entries().get(1).translated());
		assertEquals("Same", beta.entries().get(2).chineseValue());
		assertFalse(beta.entries().get(2).translated());
		assertEquals("贝塔", beta.entries().get(3).chineseValue());
		assertTrue(beta.entries().get(3).translated());
	}

	// ------------------------------------------------------------------
	// ② JAR 资源（ZipFileSystem 根 Path，模拟生产单 jar）
	// ------------------------------------------------------------------

	@Test
	void readsFromZipFileSystemRootWithoutModifyingJar(@TempDir Path tmp) throws IOException {
		Path jar = tmp.resolve("sample-mod.jar");
		TestFixtures.createJar(jar, Map.of(
				"fabric.mod.json", TestFixtures.utf8("{\"schemaVersion\":1,\"id\":\"jarns\"}"),
				"assets/jarns/lang/en_us.json", TestFixtures.utf8("{\"a\":\"Apple\",\"b\":\"Banana\",\"c\":\"Cherry\"}"),
				"assets/jarns/lang/zh_cn.json", TestFixtures.utf8("{\"a\":\"苹果\",\"b\":\"香蕉\"}")));
		byte[] before = Files.readAllBytes(jar);

		try (FileSystem fs = FileSystems.newFileSystem(jar, Map.of())) {
			Path root = fs.getPath("/");
			ExtractionResult result = extractor.extract(TestFixtures.mod("jarns", root));
			assertTrue(result.issues().isEmpty(), () -> "unexpected issues: " + result.issues());
			assertEquals(1, result.namespaces().size());
			NamespaceInfo ns = result.namespaces().get(0);
			assertEquals("jarns", ns.namespace());
			assertEquals(3, ns.englishKeyCount());
			assertEquals(2, ns.translatedKeyCount());
			assertEquals(1, ns.untranslatedKeyCount());
			assertEquals(1, ns.missingKeyCount());
			assertEquals(2.0 / 3.0, ns.coverage(), 1e-9);
			assertEquals(TranslationStatus.PARTIAL, ns.status());

			// zipfs 根路径在 ScanEngine 结果中应展示为 URI 字符串，而不是 toFile() 或裸路径
			ScanResult scan = new ScanEngine().scan(List.of(TestFixtures.mod("jarns", root)));
			assertEquals(1, scan.modCount());
			ModInfo info = scan.mods().get(0);
			assertEquals(1, info.rootPaths().size());
			String display = info.rootPaths().get(0);
			assertTrue(display.startsWith("jar:file:"), display);
			assertTrue(display.endsWith("!/"), display);
			assertEquals(3, info.englishKeyCount());
			assertEquals(2, info.translatedKeyCount());
			assertEquals(1, info.untranslatedKeyCount());
			assertEquals(TranslationStatus.PARTIAL, info.status());
		}

		// 只读扫描不得改动原 jar 字节
		assertArrayEquals(before, Files.readAllBytes(jar), "扫描不应修改原 JAR");
	}

	// ------------------------------------------------------------------
	// ③ 嵌套 jar（模拟 Loader 将 META-INF/jars/inner.jar 解到 processedMods 后作为独立 Mod 容器）
	// ------------------------------------------------------------------

	@Test
	void readsNestedJarExtractedByLoader(@TempDir Path tmp) throws IOException {
		Path work = tmp.resolve("work");
		Files.createDirectories(work);

		// inner.jar 原始内容
		Path innerSource = work.resolve("inner-src.jar");
		TestFixtures.createJar(innerSource, Map.of(
				"fabric.mod.json", TestFixtures.utf8("{\"schemaVersion\":1,\"id\":\"inner\"}"),
				"assets/inner_ns/lang/en_us.json", TestFixtures.utf8("{\"hello\":\"Hello\",\"bye\":\"Bye\"}"),
				"assets/inner_ns/lang/zh_cn.json", TestFixtures.utf8("{\"hello\":\"你好\",\"bye\":\"Bye\"}")));
		byte[] innerBytes = Files.readAllBytes(innerSource);

		// outer.jar 内嵌 META-INF/jars/inner.jar
		Path outerJar = work.resolve("outer.jar");
		TestFixtures.createJar(outerJar, Map.of(
				"fabric.mod.json", TestFixtures.utf8("{\"schemaVersion\":1,\"id\":\"outer\"}"),
				"META-INF/jars/inner.jar", innerBytes));

		// 模拟 Fabric Loader：把嵌套 jar 解到 processedMods 目录
		Path processedDir = work.resolve("processedMods");
		Files.createDirectories(processedDir);
		Path extractedInner = processedDir.resolve("inner-1.0.0.jar");
		try (FileSystem outerFs = FileSystems.newFileSystem(outerJar, Map.of())) {
			Files.copy(outerFs.getPath("META-INF/jars/inner.jar"), extractedInner);
		}

		try (FileSystem outerFs = FileSystems.newFileSystem(outerJar, Map.of());
				FileSystem innerFs = FileSystems.newFileSystem(extractedInner, Map.of())) {
			ModInput outerInput = TestFixtures.mod("outer", List.of(outerFs.getPath("/")), "PATH", null);
			ModInput innerInput = TestFixtures.mod("inner", List.of(innerFs.getPath("/")), "NESTED", "outer");

			ScanResult result = new ScanEngine().scan(List.of(innerInput, outerInput));
			assertTrue(result.allIssues().isEmpty(), () -> "unexpected issues: " + result.allIssues());
			assertEquals(2, result.modCount());
			assertEquals(List.of("inner", "outer"), result.mods().stream().map(ModInfo::id).toList());

			ModInfo inner = result.mods().get(0);
			assertEquals("NESTED", inner.originKind());
			assertEquals("outer", inner.containingModId());
			assertEquals(1, inner.namespaces().size());
			assertEquals(1, inner.rootPaths().size());
			assertTrue(inner.rootPaths().get(0).startsWith("jar:file:"), inner.rootPaths().get(0));
			NamespaceInfo ns = inner.namespaces().get(0);
			assertEquals("inner_ns", ns.namespace());
			assertEquals(2, ns.englishKeyCount());
			assertEquals(1, ns.translatedKeyCount());
			assertEquals(1, ns.sameAsEnglishKeyCount());
			assertEquals(0, ns.missingKeyCount());
			assertEquals(0.5, ns.coverage(), 1e-9);
			assertEquals(TranslationStatus.PARTIAL, ns.status());
			assertEquals(TranslationStatus.PARTIAL, inner.status());

			ModInfo outer = result.mods().get(1);
			assertEquals("PATH", outer.originKind());
			assertNull(outer.containingModId());
			assertTrue(outer.namespaces().isEmpty());
			assertEquals(0, outer.englishKeyCount());
			assertEquals(0.0, outer.coverage(), 1e-9);
			assertEquals(TranslationStatus.NO_LANGUAGE_FILES, outer.status());

			assertEquals(1, result.modsWithLanguage());
			assertEquals(1, result.namespaceCount());
			assertEquals(2, result.totalEnglishKeys());
			assertEquals(1, result.totalTranslatedKeys());
			assertEquals(1, result.totalUntranslatedKeys());
			assertEquals(0.5, result.overallCoverage(), 1e-9);
		}
	}

	// ------------------------------------------------------------------
	// ④ 损坏场景：非法 JSON / JSON 顶层非对象 / 非 UTF-8
	// ------------------------------------------------------------------

	@Test
	void corruptChineseJsonRecordsIssueAndKeepsOtherNamespaces(@TempDir Path tmp) {
		Path root = tmp.resolve("mod");
		TestFixtures.write(root, "assets/corrupt/lang/en_us.json", "{\"a\":\"A\",\"b\":\"B\"}");
		TestFixtures.write(root, "assets/corrupt/lang/zh_cn.json", "{\"a\": \"甲\", "); // 非法 JSON
		TestFixtures.write(root, "assets/ok/lang/en_us.json", "{\"x\":\"X\"}");
		TestFixtures.write(root, "assets/ok/lang/zh_cn.json", "{\"x\":\"叉\"}");

		ExtractionResult result = extractor.extract(TestFixtures.mod("m", root));
		assertEquals(List.of("corrupt", "ok"), result.namespaces().stream().map(NamespaceInfo::namespace).toList());

		NamespaceInfo corrupt = result.namespaces().get(0);
		assertTrue(corrupt.hasEnglishFile());
		assertTrue(corrupt.hasChineseFile());
		assertEquals(2, corrupt.englishKeyCount());
		assertEquals(0, corrupt.translatedKeyCount());
		assertEquals(2, corrupt.untranslatedKeyCount());
		assertEquals(2, corrupt.missingKeyCount());
		assertEquals(0, corrupt.emptyKeyCount());
		assertEquals(0, corrupt.sameAsEnglishKeyCount());
		assertEquals(0, corrupt.extraChineseKeyCount());
		assertEquals(0.0, corrupt.coverage(), 1e-9);
		assertEquals(TranslationStatus.UNTRANSLATED, corrupt.status());
		assertEquals(2, corrupt.entries().size());
		assertTrue(corrupt.entries().stream().noneMatch(LanguageEntry::translated));
		assertTrue(corrupt.entries().stream().allMatch(e -> e.chineseValue() == null));

		// 只应有 corrupt 的 1 条 issue；同 Mod 的 ok 命名空间不受影响
		assertEquals(1, result.issues().size());
		ScanIssue issue = result.issues().get(0);
		assertEquals("m", issue.modId());
		assertEquals("corrupt", issue.namespace());
		assertEquals("assets/corrupt/lang/zh_cn.json", issue.path());
		assertNotNull(issue.message());
		assertTrue(issue.message().contains("JSON"), issue.message());

		NamespaceInfo ok = result.namespaces().get(1);
		assertEquals(TranslationStatus.COMPLETE, ok.status());
		assertEquals(1, ok.englishKeyCount());
		assertEquals(1, ok.translatedKeyCount());
		assertEquals(1.0, ok.coverage(), 1e-9);
	}

	@Test
	void jsonWithNonObjectTopLevelIsReportedAndSkipped(@TempDir Path tmp) {
		Path root = tmp.resolve("mod");
		TestFixtures.write(root, "assets/arrayroot/lang/en_us.json", "[\"a\", \"b\"]");
		TestFixtures.write(root, "assets/arrayroot/lang/zh_cn.json", "{\"k\":\"值\"}");
		TestFixtures.write(root, "assets/nullroot/lang/en_us.json", "null");
		TestFixtures.write(root, "assets/stringroot/lang/en_us.json", "\"just a string\"");

		ExtractionResult result = extractor.extract(TestFixtures.mod("m", root));
		assertEquals(List.of("arrayroot", "nullroot", "stringroot"),
				result.namespaces().stream().map(NamespaceInfo::namespace).toList());
		assertEquals(3, result.issues().size());
		for (ScanIssue issue : result.issues()) {
			assertEquals("m", issue.modId());
			assertTrue(issue.message().contains("顶层不是 JSON 对象"), issue.message());
		}

		NamespaceInfo arrayRoot = result.namespaces().get(0);
		assertTrue(arrayRoot.hasEnglishFile());
		assertTrue(arrayRoot.hasChineseFile());
		assertEquals(0, arrayRoot.englishKeyCount());
		assertEquals(1, arrayRoot.extraChineseKeyCount());
		assertEquals(0.0, arrayRoot.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, arrayRoot.status());
		assertTrue(arrayRoot.entries().isEmpty());

		assertEquals(TranslationStatus.NO_ENGLISH, result.namespaces().get(1).status());
		assertEquals(TranslationStatus.NO_ENGLISH, result.namespaces().get(2).status());
	}

	@Test
	void nonUtf8FilesRecordIssueAndAreSkipped(@TempDir Path tmp) {
		Path root = tmp.resolve("mod");
		// zh_cn 为 GBK 编码中文（不是合法 UTF-8）：跳过 zh → 按 missing 统计
		TestFixtures.write(root, "assets/badzh/lang/en_us.json", "{\"a\":\"A\",\"b\":\"B\"}");
		TestFixtures.writeBytes(root, "assets/badzh/lang/zh_cn.json",
				"{\"a\":\"甲\",\"b\":\"乙\"}".getBytes(Charset.forName("GBK")));
		// en_us 为非法 UTF-8：无可用英文 → NO_ENGLISH；zh 键计 extraChinese
		TestFixtures.writeBytes(root, "assets/baden/lang/en_us.json", new byte[]{'{', (byte) 0xC3, 0x28, '}'});
		TestFixtures.write(root, "assets/baden/lang/zh_cn.json", "{\"k\":\"值\"}");

		ExtractionResult result = extractor.extract(TestFixtures.mod("m", root));
		assertEquals(List.of("baden", "badzh"), result.namespaces().stream().map(NamespaceInfo::namespace).toList());

		// baden
		NamespaceInfo baden = result.namespaces().get(0);
		assertTrue(baden.hasEnglishFile());
		assertTrue(baden.hasChineseFile());
		assertEquals(0, baden.englishKeyCount());
		assertEquals(0, baden.translatedKeyCount());
		assertEquals(1, baden.extraChineseKeyCount());
		assertEquals(0.0, baden.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, baden.status());
		assertTrue(baden.entries().isEmpty());

		// badzh
		NamespaceInfo badzh = result.namespaces().get(1);
		assertTrue(badzh.hasEnglishFile());
		assertTrue(badzh.hasChineseFile());
		assertEquals(2, badzh.englishKeyCount());
		assertEquals(0, badzh.translatedKeyCount());
		assertEquals(2, badzh.missingKeyCount());
		assertEquals(0.0, badzh.coverage(), 1e-9);
		assertEquals(TranslationStatus.UNTRANSLATED, badzh.status());
		assertTrue(badzh.entries().stream().allMatch(e -> e.chineseValue() == null));

		assertEquals(2, result.issues().size());
		ScanIssue badenIssue = result.issues().stream().filter(i -> "baden".equals(i.namespace())).findFirst().orElseThrow();
		assertEquals("assets/baden/lang/en_us.json", badenIssue.path());
		assertTrue(badenIssue.message().contains("UTF-8"), badenIssue.message());
		ScanIssue badzhIssue = result.issues().stream().filter(i -> "badzh".equals(i.namespace())).findFirst().orElseThrow();
		assertEquals("assets/badzh/lang/zh_cn.json", badzhIssue.path());
		assertTrue(badzhIssue.message().contains("UTF-8"), badzhIssue.message());
	}

	// ------------------------------------------------------------------
	// ⑤ 嵌套 JSON 扁平化 + 非字符串叶子
	// ------------------------------------------------------------------

	@Test
	void flattensNestedObjectsAndReportsNonStringLeaves(@TempDir Path tmp) {
		Path root = tmp.resolve("mod");
		TestFixtures.write(root, "assets/flat/lang/en_us.json", """
				{
				  "menu": {"file": {"open": "Open", "save": "Save"}, "edit": "Edit"},
				  "count": 3,
				  "flag": true,
				  "list": ["a", "b"],
				  "nil": null,
				  "empty": {},
				  "plain": "Plain"
				}
				""");
		TestFixtures.write(root, "assets/flat/lang/zh_cn.json", """
				{
				  "menu": {"file": {"open": "打开", "save": "保存"}, "edit": "编辑"},
				  "plain": "纯文本"
				}
				""");

		ExtractionResult result = extractor.extract(TestFixtures.mod("m", root));
		assertEquals(1, result.namespaces().size());
		NamespaceInfo ns = result.namespaces().get(0);
		assertEquals(List.of("menu.edit", "menu.file.open", "menu.file.save", "plain"),
				ns.entries().stream().map(LanguageEntry::key).toList());
		assertEquals(4, ns.englishKeyCount());
		assertEquals(4, ns.translatedKeyCount());
		assertEquals(0, ns.untranslatedKeyCount());
		assertEquals(1.0, ns.coverage(), 1e-9);
		assertEquals(TranslationStatus.COMPLETE, ns.status());
		assertEquals("Open", ns.entries().get(1).englishValue());
		assertEquals("打开", ns.entries().get(1).chineseValue());
		assertTrue(ns.entries().get(1).translated());

		// 非字符串叶子：count(NUMBER)、flag(BOOLEAN)、list(ARRAY)、nil(NULL) → 4 条 issue，且不进 en 键；
		// 空对象 "empty": {} 不产生键也不报 issue
		assertEquals(4, result.issues().size());
		for (ScanIssue issue : result.issues()) {
			assertEquals("m", issue.modId());
			assertEquals("flat", issue.namespace());
			assertEquals("assets/flat/lang/en_us.json", issue.path());
			assertTrue(issue.message().contains("非字符串"), issue.message());
		}
		List<String> messages = result.issues().stream().map(ScanIssue::message).toList();
		assertTrue(messages.stream().anyMatch(s -> s.contains("count") && s.contains("NUMBER")), messages.toString());
		assertTrue(messages.stream().anyMatch(s -> s.contains("flag") && s.contains("BOOLEAN")), messages.toString());
		assertTrue(messages.stream().anyMatch(s -> s.contains("list") && s.contains("ARRAY")), messages.toString());
		assertTrue(messages.stream().anyMatch(s -> s.contains("nil") && s.contains("NULL")), messages.toString());
	}

	// ------------------------------------------------------------------
	// ⑥ 空文件 / 仅中文命名空间 / 多 root 合并
	// ------------------------------------------------------------------

	@Test
	void handlesEmptyFilesAndChineseOnlyNamespace(@TempDir Path tmp) {
		Path root = tmp.resolve("mod");
		TestFixtures.write(root, "assets/emptyfile/lang/en_us.json", "");
		TestFixtures.write(root, "assets/emptyfile/lang/zh_cn.json", "{}");
		TestFixtures.write(root, "assets/whitespace/lang/en_us.json", "   \n\t  ");
		TestFixtures.write(root, "assets/zhonly/lang/zh_cn.json", "{\"k\":\"值\"}");

		ExtractionResult result = extractor.extract(TestFixtures.mod("m", root));
		assertTrue(result.issues().isEmpty(), () -> "unexpected issues: " + result.issues());
		assertEquals(List.of("emptyfile", "whitespace", "zhonly"),
				result.namespaces().stream().map(NamespaceInfo::namespace).toList());

		NamespaceInfo empty = result.namespaces().get(0);
		assertTrue(empty.hasEnglishFile());
		assertTrue(empty.hasChineseFile());
		assertEquals(0, empty.englishKeyCount());
		assertEquals(0, empty.translatedKeyCount());
		assertEquals(0, empty.untranslatedKeyCount());
		assertEquals(0, empty.missingKeyCount());
		assertEquals(0, empty.extraChineseKeyCount());
		assertEquals(0.0, empty.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, empty.status());
		assertTrue(empty.entries().isEmpty());

		NamespaceInfo whitespace = result.namespaces().get(1);
		assertTrue(whitespace.hasEnglishFile());
		assertFalse(whitespace.hasChineseFile());
		assertEquals(0, whitespace.englishKeyCount());
		assertEquals(TranslationStatus.NO_ENGLISH, whitespace.status());
		assertTrue(whitespace.entries().isEmpty());

		NamespaceInfo zhOnly = result.namespaces().get(2);
		assertFalse(zhOnly.hasEnglishFile());
		assertTrue(zhOnly.hasChineseFile());
		assertEquals(0, zhOnly.englishKeyCount());
		assertEquals(0, zhOnly.translatedKeyCount());
		assertEquals(1, zhOnly.extraChineseKeyCount());
		assertEquals(0.0, zhOnly.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_ENGLISH, zhOnly.status());
		assertTrue(zhOnly.entries().isEmpty());
	}

	@Test
	void mergesLanguageFilesForSameNamespaceAcrossRoots(@TempDir Path tmp) {
		Path mainRes = tmp.resolve("resources-main");
		Path clientRes = tmp.resolve("resources-client");
		TestFixtures.write(mainRes, "assets/shared/lang/en_us.json", "{\"a\":\"A\",\"b\":\"B\"}");
		TestFixtures.write(mainRes, "assets/shared/lang/zh_cn.json", "{\"a\":\"甲\"}");
		// 后出现的同名 en_us 被忽略（同一文件的 first-wins）；新命名空间 client_only 仍会被收录
		TestFixtures.write(clientRes, "assets/shared/lang/en_us.json", "{\"z\":\"Z\"}");
		TestFixtures.write(clientRes, "assets/client_only/lang/en_us.json", "{\"c\":\"C\"}");

		ExtractionResult result = extractor.extract("m", List.of(mainRes, clientRes));
		assertTrue(result.issues().isEmpty(), () -> "unexpected issues: " + result.issues());
		assertEquals(List.of("client_only", "shared"), result.namespaces().stream().map(NamespaceInfo::namespace).toList());

		NamespaceInfo clientOnly = result.namespaces().get(0);
		assertEquals(1, clientOnly.englishKeyCount());
		assertEquals(TranslationStatus.UNTRANSLATED, clientOnly.status());

		NamespaceInfo shared = result.namespaces().get(1);
		assertEquals(2, shared.englishKeyCount()); // 来自 mainRes，clientRes 的同名 en_us 被忽略
		assertEquals(1, shared.translatedKeyCount());
		assertEquals(1, shared.missingKeyCount());
		assertEquals(0.5, shared.coverage(), 1e-9);
		assertEquals(TranslationStatus.PARTIAL, shared.status());
		assertEquals(List.of("a", "b"), shared.entries().stream().map(LanguageEntry::key).toList());
	}

	@Test
	void emptyOrNullRootsProduceEmptyResult() {
		ExtractionResult empty = extractor.extract("m", List.of());
		assertTrue(empty.namespaces().isEmpty());
		assertTrue(empty.issues().isEmpty());
		ExtractionResult nullRoots = extractor.extract("m", null);
		assertTrue(nullRoots.namespaces().isEmpty());
		assertTrue(nullRoots.issues().isEmpty());
		ExtractionResult nullInput = extractor.extract((ModInput) null);
		assertTrue(nullInput.namespaces().isEmpty());
		assertTrue(nullInput.issues().isEmpty());
	}

	// ------------------------------------------------------------------
	// ⑦ 单 Mod 失败隔离
	// ------------------------------------------------------------------

	@Test
	void singleModFailureIsIsolatedByScanEngine(@TempDir Path tmp) throws IOException {
		Path good1 = tmp.resolve("good1");
		TestFixtures.write(good1, "assets/g1/lang/en_us.json", "{\"a\":\"A\"}");
		TestFixtures.write(good1, "assets/g1/lang/zh_cn.json", "{\"a\":\"甲\"}");
		Path good2 = tmp.resolve("good2");
		TestFixtures.write(good2, "assets/g2/lang/en_us.json", "{\"x\":\"X\",\"y\":\"Y\"}");
		TestFixtures.write(good2, "assets/g2/lang/zh_cn.json", "{\"x\":\"叉\"}");
		Path missingRoot = tmp.resolve("no-such-root");
		Path corruptJar = tmp.resolve("broken.jar");
		Files.write(corruptJar, new byte[]{0x50, 0x4b, 0x03, 0x04, 0x00, 0x01, 0x02, 0x03}); // 非法 zip 的文件路径

		List<ModInput> inputs = List.of(
				TestFixtures.mod("zeta_good", good1),
				TestFixtures.mod("bad_missing_root", missingRoot),
				TestFixtures.mod("bad_corrupt_zip", corruptJar),
				TestFixtures.mod("alpha_good", good2));

		ScanResult result = new ScanEngine().scan(inputs);

		assertEquals(4, result.modCount());
		assertEquals(4, result.mods().size());
		assertEquals(List.of("alpha_good", "bad_corrupt_zip", "bad_missing_root", "zeta_good"),
				result.mods().stream().map(ModInfo::id).toList());

		// 正常的两个 Mod 数据完整
		ModInfo alpha = result.mods().get(0);
		assertEquals(2, alpha.englishKeyCount());
		assertEquals(1, alpha.translatedKeyCount());
		assertEquals(1, alpha.untranslatedKeyCount());
		assertEquals(0.5, alpha.coverage(), 1e-9);
		assertEquals(TranslationStatus.PARTIAL, alpha.status());
		assertTrue(alpha.issues().isEmpty());
		assertEquals(List.of("g2"), alpha.namespaces().stream().map(NamespaceInfo::namespace).toList());

		ModInfo zeta = result.mods().get(3);
		assertEquals(1, zeta.englishKeyCount());
		assertEquals(1, zeta.translatedKeyCount());
		assertEquals(0, zeta.untranslatedKeyCount());
		assertEquals(1.0, zeta.coverage(), 1e-9);
		assertEquals(TranslationStatus.COMPLETE, zeta.status());
		assertTrue(zeta.issues().isEmpty());

		// 坏 root（不存在）→ 空 namespaces + issue + NO_LANGUAGE_FILES
		ModInfo badMissing = result.mods().get(2);
		assertTrue(badMissing.namespaces().isEmpty());
		assertEquals(0, badMissing.englishKeyCount());
		assertEquals(0.0, badMissing.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_LANGUAGE_FILES, badMissing.status());
		assertEquals(1, badMissing.issues().size());
		assertEquals("bad_missing_root", badMissing.issues().get(0).modId());
		assertNotNull(badMissing.issues().get(0).message());
		assertEquals(1, badMissing.rootPaths().size());
		assertEquals(missingRoot.toString(), badMissing.rootPaths().get(0));

		// 坏 root（普通文件路径，模拟坏 jar）→ 同样被隔离
		ModInfo badZip = result.mods().get(1);
		assertTrue(badZip.namespaces().isEmpty());
		assertEquals(0, badZip.englishKeyCount());
		assertEquals(0.0, badZip.coverage(), 1e-9);
		assertEquals(TranslationStatus.NO_LANGUAGE_FILES, badZip.status());
		assertEquals(1, badZip.issues().size());
		assertEquals("bad_corrupt_zip", badZip.issues().get(0).modId());
		assertNotNull(badZip.issues().get(0).message());

		// 汇总只统计成功数据
		assertEquals(2, result.modsWithLanguage());
		assertEquals(2, result.namespaceCount());
		assertEquals(3, result.totalEnglishKeys());
		assertEquals(2, result.totalTranslatedKeys());
		assertEquals(1, result.totalUntranslatedKeys());
		assertEquals(2.0 / 3.0, result.overallCoverage(), 1e-9);
		assertEquals(2, result.allIssues().size());
		assertTrue(result.durationMillis() >= 0);
	}

	@Test
	void engineCatchesRuntimeExceptionThrownByExtractorPerMod(@TempDir Path tmp) {
		Path good = tmp.resolve("good");
		TestFixtures.write(good, "assets/g/lang/en_us.json", "{\"a\":\"A\"}");
		TestFixtures.write(good, "assets/g/lang/zh_cn.json", "{\"a\":\"甲\"}");

		// 故意让某个 Mod 的提取过程抛出运行时异常，验证 ScanEngine 的逐 Mod try/catch
		LanguageExtractor exploding = new LanguageExtractor() {
			@Override
			public ExtractionResult extract(ModInput input) {
				if ("boom".equals(input.id())) {
					throw new IllegalStateException("kaboom");
				}
				return super.extract(input);
			}
		};

		ScanResult result = new ScanEngine(exploding).scan(List.of(
				TestFixtures.mod("boom", tmp.resolve("whatever")),
				TestFixtures.mod("ok", good)));

		assertEquals(2, result.modCount());
		assertEquals(List.of("boom", "ok"), result.mods().stream().map(ModInfo::id).toList());

		ModInfo boom = result.mods().get(0);
		assertTrue(boom.namespaces().isEmpty());
		assertEquals(0, boom.englishKeyCount());
		assertEquals(TranslationStatus.NO_LANGUAGE_FILES, boom.status());
		assertEquals(1, boom.issues().size());
		assertEquals("boom", boom.issues().get(0).modId());
		assertTrue(boom.issues().get(0).message().contains("kaboom"), boom.issues().get(0).message());

		ModInfo ok = result.mods().get(1);
		assertTrue(ok.issues().isEmpty());
		assertEquals(1, ok.englishKeyCount());
		assertEquals(1, ok.translatedKeyCount());
		assertEquals(TranslationStatus.COMPLETE, ok.status());
		assertEquals(1, result.allIssues().size());
	}
}
