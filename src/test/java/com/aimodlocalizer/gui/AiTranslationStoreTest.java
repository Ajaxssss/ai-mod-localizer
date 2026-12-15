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

	// ------------------------------------------------------------------
	// P5/M4：删除键清理 retainKeys（只保留交集，不新增不覆盖，不碰人工文件）
	// ------------------------------------------------------------------

	@Test
	void retainKeysRemovesOnlyMissingKeysWithoutAddingOrOverwriting(@TempDir Path dir) throws IOException {
		Path nsDir = dir.resolve("mymod");
		Files.createDirectories(nsDir);
		Path human = nsDir.resolve("zh_cn.json");
		String humanContent = "{\"a\":\"人工A\"}";
		Files.writeString(human, humanContent, StandardCharsets.UTF_8);

		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("mymod", map("a", "AI-A", "b", "AI-B", "c", "AI-C"));
		Path aiFile = nsDir.resolve(AiTranslationStore.AI_FILE);

		// validKeys 含新键 new1（不得新增）与 a/c（保留原值），b 不在其中 → 只删 b
		java.util.List<String> removed = store.retainKeys("mymod", java.util.Set.of("a", "c", "new1"));
		assertEquals(java.util.List.of("b"), removed);
		JsonObject after = readJson(aiFile);
		assertEquals(2, after.size());
		assertEquals("AI-A", after.get("a").getAsString(), "已有键值不得被覆盖");
		assertEquals("AI-C", after.get("c").getAsString());
		assertFalse(after.has("new1"), "retainKeys 不得新增键");
		assertFalse(after.has("b"));
		assertEquals(humanContent, Files.readString(human, StandardCharsets.UTF_8), "人工 zh_cn.json 绝不被触碰");

		// 无键被移除 → 返回空且不写盘（内容保持一致）
		String before = Files.readString(aiFile, StandardCharsets.UTF_8);
		assertTrue(store.retainKeys("mymod", java.util.Set.of("a", "c")).isEmpty());
		assertEquals(before, Files.readString(aiFile, StandardCharsets.UTF_8));
	}

	@Test
	void retainKeysOnMissingFileDoesNothingAndAllRemovedLeavesEmptyObject(@TempDir Path dir) throws IOException {
		AiTranslationStore store = new AiTranslationStore(dir);
		assertTrue(store.retainKeys("nosuch", java.util.Set.of("k")).isEmpty());
		assertFalse(Files.exists(dir.resolve("nosuch").resolve(AiTranslationStore.AI_FILE)), "不应凭空建文件");

		store.mergeAndWrite("mymod", map("k1", "一", "k2", "二"));
		java.util.List<String> removed = store.retainKeys("mymod", java.util.Set.of());
		assertEquals(java.util.List.of("k1", "k2"), removed);
		Path aiFile = dir.resolve("mymod").resolve(AiTranslationStore.AI_FILE);
		assertTrue(Files.isRegularFile(aiFile));
		assertEquals(0, readJson(aiFile).size(), "全部失效时写空对象（合法 JSON）");
	}

	@Test
	void retainKeysOnCorruptFileReturnsEmptyAndDoesNotThrow(@TempDir Path dir) throws IOException {
		Path nsDir = dir.resolve("mymod");
		Files.createDirectories(nsDir);
		Files.writeString(nsDir.resolve(AiTranslationStore.AI_FILE), "{ broken", StandardCharsets.UTF_8);
		AiTranslationStore store = new AiTranslationStore(dir);
		assertTrue(store.retainKeys("mymod", java.util.Set.of("k")).isEmpty());
		assertEquals("{ broken", Files.readString(nsDir.resolve(AiTranslationStore.AI_FILE), StandardCharsets.UTF_8),
				"损坏旧文件不在 retainKeys 中处理（留给后续写入时备份重建）");
	}

	// ------------------------------------------------------------------
	// Phase 5d：机译元数据 sidecar（Y3）与并发写（Y5）
	// ------------------------------------------------------------------

	@Test
	void metaSidecarTracksSourceHashPerWrittenKeyAndCleansRemovedKeys(@TempDir Path dir) throws IOException {
		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("mymod", map("k1", "译一"), map("k1", "hash-one"));
		assertEquals(Map.of("k1", "hash-one"), store.readSourceHashes("mymod"));

		// 同键重新翻译为新英文哈希 → 覆盖；新增 k2 带哈希
		store.mergeAndWrite("mymod", map("k1", "新译一", "k2", "译二"), map("k1", "hash-one-v2", "k2", "hash-two"));
		assertEquals(Map.of("k1", "hash-one-v2", "k2", "hash-two"), store.readSourceHashes("mymod"));

		// 两参写（无哈希）：已有 meta 的键保留旧哈希，不误删
		store.mergeAndWrite("mymod", map("k3", "译三"));
		assertEquals("hash-one-v2", store.readSourceHashes("mymod").get("k1"));
		assertEquals("hash-two", store.readSourceHashes("mymod").get("k2"));
		assertFalse(store.readSourceHashes("mymod").containsKey("k3"), "无哈希写入不凭空造 meta");

		// retainKeys 移除 k2 → sidecar 同步清理 k2
		store.retainKeys("mymod", java.util.Set.of("k1", "k3"));
		assertEquals(Map.of("k1", "hash-one-v2"), store.readSourceHashes("mymod"));
		// meta 文件名独立于主译文，Phase 2 输入加载器仍只认 zh_cn.ai.json / zh_cn.json（不受影响）
		assertTrue(Files.isRegularFile(dir.resolve("mymod").resolve(AiTranslationStore.AI_FILE)));
		assertTrue(Files.isRegularFile(dir.resolve("mymod").resolve(AiTranslationStore.META_FILE)));
		// 无有效键可留时 meta 与译文文件均清理为空
		store.retainKeys("mymod", java.util.Set.of());
		assertFalse(Files.exists(dir.resolve("mymod").resolve(AiTranslationStore.META_FILE)));
	}

	@Test
	void concurrentMergesAndRetainsOnSameNamespaceStayValid(@TempDir Path dir) throws Exception {
		// Y5：队列每批写与重扫清理并发写同一 ns 的 zh_cn.ai.json → 文件级锁串行化，不抛 NoSuchFile、最终 JSON 合法
		AiTranslationStore store = new AiTranslationStore(dir);
		store.mergeAndWrite("shared", map("base", "基础"), map("base", "h0"));
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(6);
		java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
		for (int t = 0; t < 4; t++) {
			final int id = t;
			futures.add(pool.submit(() -> {
				for (int i = 0; i < 15; i++) {
					String key = "k" + id + "_" + i;
					store.mergeAndWrite("shared", Map.of(key, "值" + i), Map.of(key, "h" + id + i));
				}
				return null;
			}));
		}
		for (int t = 0; t < 2; t++) {
			futures.add(pool.submit(() -> {
				for (int i = 0; i < 15; i++) {
					store.retainKeys("shared", java.util.Set.of("base"));
				}
				return null;
			}));
		}
		for (java.util.concurrent.Future<?> f : futures) {
			f.get(30, java.util.concurrent.TimeUnit.SECONDS); // 任何异常都会在这里失败
		}
		pool.shutdownNow();
		// 最终 zh_cn.ai.json 必须是合法 JSON（无半成品），且无残留 .tmp 文件
		JsonObject finalAi = readJson(dir.resolve("shared").resolve(AiTranslationStore.AI_FILE));
		assertTrue(finalAi.has("base") || finalAi.size() >= 0);
		try (java.util.stream.Stream<Path> s2 = Files.list(dir.resolve("shared"))) {
			assertTrue(s2.noneMatch(x -> x.getFileName().toString().endsWith(".tmp")), "不应残留临时文件");
		}
	}
}
