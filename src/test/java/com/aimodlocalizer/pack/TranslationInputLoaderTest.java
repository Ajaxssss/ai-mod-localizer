package com.aimodlocalizer.pack;

import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link TranslationInputLoader} 输入读取测试。 */
class TranslationInputLoaderTest {

	private final TranslationInputLoader loader = new TranslationInputLoader();

	private static void write(Path root, String relative, String content) {
		try {
			Path file = root.resolve(relative);
			Files.createDirectories(file.getParent());
			Files.writeString(file, content, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	private static void writeBytes(Path root, String relative, byte[] content) {
		try {
			Path file = root.resolve(relative);
			Files.createDirectories(file.getParent());
			Files.write(file, content);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	@Test
	void readsHumanAndGeneratedFiles(@TempDir Path tmp) {
		Path dir = tmp.resolve("translations");
		write(dir, "mod_a/zh_cn.json", "{\"a\":\"甲\",\"b\":\"乙\"}");
		write(dir, "mod_a/zh_cn.ai.json", "{\"c\":\"丙\",\"a\":\"AI甲\"}");

		LoadResult result = loader.load(dir);
		assertTrue(result.issues().isEmpty(), () -> result.issues().toString());
		assertEquals(1, result.namespaces().size());
		NamespaceTranslations ns = result.namespaces().get(0);
		assertEquals("mod_a", ns.namespace());
		assertEquals("甲", ns.human().get("a"));
		assertEquals("乙", ns.human().get("b"));
		assertEquals(2, ns.human().size());
		assertEquals("丙", ns.generated().get("c"));
		assertEquals("AI甲", ns.generated().get("a"));
		assertEquals(2, ns.generated().size());
	}

	@Test
	void humanOnlyFileIsAllowed(@TempDir Path tmp) {
		Path dir = tmp.resolve("translations");
		write(dir, "modmenu/zh_cn.json", "{\"modmenu.title\":\"模组【测试】\",\"modmenu.search\":\"搜索【测试】\"}");

		LoadResult result = loader.load(dir);
		assertTrue(result.issues().isEmpty(), () -> result.issues().toString());
		assertEquals(1, result.namespaces().size());
		NamespaceTranslations ns = result.namespaces().get(0);
		assertEquals("modmenu", ns.namespace());
		assertEquals("模组【测试】", ns.human().get("modmenu.title"));
		assertTrue(ns.generated().isEmpty());
	}

	@Test
	void badJsonRecordsIssueAndOtherNamespacesStillLoad(@TempDir Path tmp) {
		Path dir = tmp.resolve("translations");
		write(dir, "bad/zh_cn.json", "{\"a\": \"甲\", "); // 非法 JSON
		write(dir, "bad/zh_cn.ai.json", "{\"fromAi\":\"AI 值\"}");
		write(dir, "good/zh_cn.json", "{\"g\":\"好\"}");

		LoadResult result = loader.load(dir);
		// bad 的人类文件坏了，但它的 ai 文件仍可用 → bad 仍产出（human 为空）
		assertEquals(List.of("bad", "good"), result.namespaces().stream().map(NamespaceTranslations::namespace).toList());
		NamespaceTranslations bad = result.namespaces().get(0);
		assertTrue(bad.human().isEmpty());
		assertEquals("AI 值", bad.generated().get("fromAi"));
		NamespaceTranslations good = result.namespaces().get(1);
		assertEquals("好", good.human().get("g"));

		assertEquals(1, result.issues().size());
		String issue = result.issues().get(0);
		assertTrue(issue.contains("bad/zh_cn.json"), issue);
		assertTrue(issue.contains("JSON"), issue);
	}

	@Test
	void nonStringValuesRecordIssuesAndAreSkipped(@TempDir Path tmp) {
		Path dir = tmp.resolve("translations");
		write(dir, "partial/zh_cn.json", """
				{
				  "ok": "好",
				  "num": 123,
				  "flag": true,
				  "nested": {"x": "y"},
				  "arr": ["a"],
				  "nil": null
				}
				""");

		LoadResult result = loader.load(dir);
		assertEquals(1, result.namespaces().size());
		NamespaceTranslations ns = result.namespaces().get(0);
		assertEquals(1, ns.human().size());
		assertEquals("好", ns.human().get("ok"));
		assertEquals(5, result.issues().size(), () -> result.issues().toString());
		for (String issue : result.issues()) {
			assertTrue(issue.contains("partial/zh_cn.json"), issue);
			assertTrue(issue.contains("非字符串"), issue);
		}
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("num") && s.contains("NUMBER")));
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("flag") && s.contains("BOOLEAN")));
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("nested") && s.contains("OBJECT")));
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("arr") && s.contains("ARRAY")));
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("nil") && s.contains("NULL")));
	}

	@Test
	void nonObjectTopLevelIsRejectedWithIssue(@TempDir Path tmp) {
		Path dir = tmp.resolve("translations");
		write(dir, "arr/zh_cn.json", "[1, 2, 3]");
		write(dir, "good/zh_cn.json", "{\"g\":\"好\"}");

		LoadResult result = loader.load(dir);
		assertEquals(List.of("good"), result.namespaces().stream().map(NamespaceTranslations::namespace).toList());
		assertEquals(1, result.issues().size());
		assertTrue(result.issues().get(0).contains("arr/zh_cn.json"), result.issues().get(0));
		assertTrue(result.issues().get(0).contains("顶层不是对象"), result.issues().get(0));
	}

	@Test
	void invalidNamespaceDirectoriesAreRejected(@TempDir Path tmp) throws IOException {
		Path dir = tmp.resolve("translations");
		write(dir, "Bad_Upper/zh_cn.json", "{\"a\":\"甲\"}");
		write(dir, "a..b/zh_cn.json", "{\"a\":\"甲\"}");
		write(dir, "中文名/zh_cn.json", "{\"a\":\"甲\"}");
		write(dir, "ok.ns-1_x/zh_cn.json", "{\"k\":\"值\"}");
		write(dir, "readme.txt", "top-level files are ignored");

		LoadResult result = loader.load(dir);
		assertEquals(List.of("ok.ns-1_x"), result.namespaces().stream().map(NamespaceTranslations::namespace).toList());
		assertEquals(3, result.issues().size(), () -> result.issues().toString());
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("Bad_Upper")));
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("a..b")));
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("中文名")));
	}

	@Test
	void emptyMissingOrNullDirectoryGivesEmptyResult(@TempDir Path tmp) {
		Path emptyDir = tmp.resolve("translations-empty");
		try {
			Files.createDirectories(emptyDir);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
		for (Path p : new Path[]{emptyDir, tmp.resolve("does-not-exist"), null}) {
			LoadResult result = loader.load(p);
			assertEquals(0, result.namespaces().size());
			assertTrue(result.issues().isEmpty());
		}
	}

	@Test
	void blankOrEmptyFilesRecordIssueAndAreIgnored(@TempDir Path tmp) {
		Path dir = tmp.resolve("translations");
		write(dir, "blank/zh_cn.json", "   \n\t ");
		write(dir, "blank/zh_cn.ai.json", "{}"); // 合法空对象：不记 issue，但不贡献键
		write(dir, "emptyobj/zh_cn.json", "{}");
		write(dir, "good/zh_cn.json", "{\"g\":\"好\"}");

		LoadResult result = loader.load(dir);
		assertEquals(List.of("good"), result.namespaces().stream().map(NamespaceTranslations::namespace).toList());
		assertEquals(1, result.issues().size(), () -> result.issues().toString());
		assertTrue(result.issues().get(0).contains("blank/zh_cn.json"), result.issues().get(0));
	}

	@Test
	void bomIsToleratedAndNonUtf8RecordsIssue(@TempDir Path tmp) {
		Path dir = tmp.resolve("translations");
		write(dir, "bom/zh_cn.json", "\uFEFF{\"k\":\"值\"}");
		// 非法 UTF-8 字节序列（0xC3 0x28 不是合法的 UTF-8 两字节序列）
		writeBytes(dir, "gbk/zh_cn.json", new byte[]{'{', '"', 'k', '"', ':', '"', (byte) 0xC3, 0x28, '"', '}'});

		LoadResult result = loader.load(dir);
		assertEquals(List.of("bom"), result.namespaces().stream().map(NamespaceTranslations::namespace).toList());
		assertEquals("值", result.namespaces().get(0).human().get("k"));
		assertEquals(1, result.issues().size(), () -> result.issues().toString());
		String issue = result.issues().get(0);
		assertNotNull(issue);
		assertTrue(issue.contains("gbk/zh_cn.json"), issue);
		assertTrue(issue.contains("UTF-8"), issue);
	}
}
