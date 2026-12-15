package com.aimodlocalizer.gui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link AiTranslationStore} 测试：zh_cn.ai.json 合并写盘、UTF-8 中文、损坏备份、非法 namespace 拒绝。 */
class AiTranslationStoreTest {

	private static Map<String, String> map(String... kv) {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < kv.length; i += 2) {
			m.put(kv[i], kv[i + 1]);
		}
		return m;
	}

	private static JsonObject readJson(Path file) throws IOException {
		return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
	}

	@Test
	void writesFlatUtf8JsonUnderNamespaceDir(@TempDir Path dir) throws IOException {
		AiTranslationStore store = new AiTranslationStore(dir);
		AiTranslationStore.WriteResult r = store.mergeAndWrite("fabric-api", map("item.apple", "苹果", "item.sword", "钻石 %s 剑"));

		assertTrue(r.written());
		assertEquals("fabric-api", r.namespace());
		assertEquals(2, r.totalKeys());
		assertEquals(2, r.addedKeys());
		assertEquals(0, r.overwrittenKeys());
		assertEquals(dir.resolve("fabric-api").resolve("zh_cn.ai.json"), r.file());
		assertTrue(Files.isRegularFile(r.file()));

		// 原文中文直接以 UTF-8 落盘（不做 ASCII 转义），方便人工查看与 Phase 2 加载器读取
		String text = Files.readString(r.file(), StandardCharsets.UTF_8);
		assertTrue(text.contains("苹果"), text);
		assertTrue(text.contains("钻石 %s 剑"), text);
		JsonObject obj = readJson(r.file());
		assertEquals("苹果", obj.get("item.apple").getAsString());
		assertEquals("钻石 %s 剑", obj.get("item.sword").getAsString());

		// 原子写：临时文件不残留，不变量目录下散落 .tmp
		assertFalse(Files.exists(dir.resolve("fabric-api").resolve("zh_cn.ai.json.tmp")));
	}

	@Test
	void mergeKeepsOldKeysAndOverridesSameKeys(@TempDir Path dir) throws IOException {
		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("mymod", map("a", "甲", "b", "乙"));
		AiTranslationStore.WriteResult second = store.mergeAndWrite("mymod", map("b", "新乙", "c", "丙"));

		assertTrue(second.written());
		assertEquals(3, second.totalKeys());
		assertEquals(1, second.addedKeys());
		assertEquals(1, second.overwrittenKeys());

		JsonObject obj = readJson(second.file());
		assertEquals("甲", obj.get("a").getAsString(), "旧键必须保留");
		assertEquals("新乙", obj.get("b").getAsString(), "同键必须被新译文覆盖（合并写回）");
		assertEquals("丙", obj.get("c").getAsString());
	}

	@Test
	void emptyTranslationsDoNotWriteFile(@TempDir Path dir) throws IOException {
		AiTranslationStore store = new AiTranslationStore(dir);
		AiTranslationStore.WriteResult r = store.mergeAndWrite("mymod", Map.of());
		assertFalse(r.written());
		assertFalse(Files.exists(dir.resolve("mymod").resolve("zh_cn.ai.json")));
	}

	@Test
	void corruptExistingFileIsBackedUpAndRebuilt(@TempDir Path dir) throws IOException {
		Path nsDir = dir.resolve("mymod");
		Files.createDirectories(nsDir);
		Path file = nsDir.resolve(AiTranslationStore.AI_FILE);
		Files.writeString(file, "{ this is not valid json", StandardCharsets.UTF_8);

		AiTranslationStore store = new AiTranslationStore(dir);
		AiTranslationStore.WriteResult r = store.mergeAndWrite("mymod", map("k", "值"));

		assertTrue(r.backupCreated());
		assertTrue(r.written());
		assertEquals(1, r.totalKeys());
		assertEquals("值", readJson(file).get("k").getAsString());
		Path backup = nsDir.resolve(AiTranslationStore.CORRUPT_BACKUP_FILE);
		assertTrue(Files.isRegularFile(backup), "损坏的旧文件应先备份再重建");
		assertTrue(Files.readString(backup, StandardCharsets.UTF_8).contains("not valid json"));

		// 第二次写入正常合并，不再产生备份
		AiTranslationStore.WriteResult second = store.mergeAndWrite("mymod", map("k2", "值2"));
		assertFalse(second.backupCreated());
		assertEquals(2, second.totalKeys());
	}

	@Test
	void invalidNamespacesAreRejectedToPreventPathTraversal(@TempDir Path dir) {
		AiTranslationStore store = new AiTranslationStore(dir);
		for (String bad : new String[]{"../evil", "a/b", "a\\b", "..", "UPPER", "", "空间"}) {
			assertThrows(IllegalArgumentException.class, () -> store.mergeAndWrite(bad, map("k", "v")), "应拒绝: " + bad);
			assertThrows(IllegalArgumentException.class, () -> store.fileFor(bad), "应拒绝: " + bad);
		}
		assertThrows(IllegalArgumentException.class, () -> new AiTranslationStore(null));
	}

	@Test
	void humanZhCnFileIsNeverTouched(@TempDir Path dir) throws IOException {
		Path nsDir = dir.resolve("mymod");
		Files.createDirectories(nsDir);
		Path human = nsDir.resolve("zh_cn.json");
		String humanContent = "{\n  \"k\": \"人工译文\"\n}\n";
		Files.writeString(human, humanContent, StandardCharsets.UTF_8);

		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("mymod", map("k", "AI译文", "k2", "AI译文2"));

		assertEquals(humanContent, Files.readString(human, StandardCharsets.UTF_8), "人工 zh_cn.json 不得被改动");
		JsonObject ai = readJson(nsDir.resolve(AiTranslationStore.AI_FILE));
		assertEquals("AI译文", ai.get("k").getAsString());
		assertEquals("AI译文2", ai.get("k2").getAsString());
	}
}
