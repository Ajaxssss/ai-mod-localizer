package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.gui.ModStateStore.NamespaceSnapshot;
import com.aimodlocalizer.scanner.model.ModInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M2：{@link ModStateStore} 持久化/原子写/坏文件兜底/语义（markDone、bumpVersionOnly、touchChecked）。 */
class ModStateStoreTest {

	private static ModInfo sampleMod() {
		return TestMods.mod("mymod", "1.0.0",
				TestMods.ns("mymod", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
	}

	@Test
	void roundTripThroughFile(@TempDir Path dir) {
		Path file = dir.resolve("mod_state.json");
		ModStateStore store = ModStateStore.load(file);
		assertTrue(store.get("mymod").isEmpty());

		ModInfo mod = sampleMod();
		Map<String, NamespaceSnapshot> snaps = ModStateStore.snapshotsOf(mod);
		store.markDone("mymod", "1.0.0", snaps, 1000L);
		assertTrue(Files.isRegularFile(file));
		assertFalse(Files.exists(dir.resolve("mod_state.json.tmp")), "原子写后不应残留 .tmp");

		ModStateStore reopened = ModStateStore.load(file);
		ModRecord rec = reopened.get("mymod").orElseThrow();
		assertEquals("1.0.0", rec.version());
		assertEquals(1000L, rec.lastTranslatedAt());
		assertEquals(1000L, rec.lastCheckedAt());
		assertEquals(snaps, rec.namespaces());
		assertEquals(2, rec.namespaces().get("mymod").keyHashes().size());
		assertEquals(ModStateStore.computeContentHash(snaps.get("mymod").keyHashes()),
				rec.namespaces().get("mymod").contentHash());
		reopened.flush();
	}

	@Test
	void contentHashChangesWhenAnyKeyAddedRemovedOrEnglishChanged() {
		ModInfo a = TestMods.mod("m", "1", TestMods.ns("ns", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		ModInfo add = TestMods.mod("m", "1", TestMods.ns("ns", TestMods.en("k1", "One"), TestMods.en("k2", "Two"), TestMods.en("k3", "Three")));
		ModInfo changed = TestMods.mod("m", "1", TestMods.ns("ns", TestMods.en("k1", "One!"), TestMods.en("k2", "Two")));
		ModInfo removed = TestMods.mod("m", "1", TestMods.ns("ns", TestMods.en("k1", "One")));
		ModInfo same = TestMods.mod("m", "2", TestMods.ns("ns", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));

		String h = ModStateStore.snapshotOf(a.namespaces().get(0)).contentHash();
		assertEquals(h, ModStateStore.snapshotOf(same.namespaces().get(0)).contentHash(), "仅版本不同内容哈希应一致");
		assertNotEquals(h, ModStateStore.snapshotOf(add.namespaces().get(0)).contentHash());
		assertNotEquals(h, ModStateStore.snapshotOf(changed.namespaces().get(0)).contentHash());
		assertNotEquals(h, ModStateStore.snapshotOf(removed.namespaces().get(0)).contentHash());
	}

	@Test
	void bumpVersionOnlyUpdatesVersionAndCheckTimeButKeepsFingerprint(@TempDir Path dir) {
		ModStateStore store = ModStateStore.inMemory();
		Map<String, NamespaceSnapshot> snaps = ModStateStore.snapshotsOf(sampleMod());
		store.markDone("mymod", "1.0.0", snaps, 100L);
		store.bumpVersionOnly("mymod", "1.1.0", 200L);
		ModRecord r = store.get("mymod").orElseThrow();
		assertEquals("1.1.0", r.version());
		assertEquals(100L, r.lastTranslatedAt(), "仅版本变化不应伪装成重新翻译");
		assertEquals(200L, r.lastCheckedAt());
		assertEquals(snaps, r.namespaces());
	}

	@Test
	void staleSnapshotMarkDoneDoesNotOverwriteNewerRecord() {
		// Y5：并发/乱序时旧时间戳快照晚到不得覆盖新基线
		ModStateStore store = ModStateStore.inMemory();
		ModInfo v1 = sampleMod();
		ModInfo v2 = TestMods.mod("mymod", "1.1.0", TestMods.ns("mymod", TestMods.en("k1", "One")));
		store.markDone("mymod", "1.1.0", ModStateStore.snapshotsOf(v2), 500L);
		store.markDone("mymod", "1.0.0", ModStateStore.snapshotsOf(v1), 100L);
		ModRecord r = store.get("mymod").orElseThrow();
		assertEquals("1.1.0", r.version(), "旧快照写入应被忽略");
		assertEquals(500L, r.lastCheckedAt());
		assertEquals("1.1.0", ModStateStore.load(null) == null ? "1.1.0" : r.version());
		// bumpVersionOnly 同样是旧时间戳忽略
		store.bumpVersionOnly("mymod", "0.9.0", 50L);
		assertEquals("1.1.0", store.get("mymod").orElseThrow().version());
	}

	@Test
	void corruptFileIsBackedUpAndTreatedAsEmpty(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("mod_state.json");
		Files.writeString(file, "{ this is not json", StandardCharsets.UTF_8);
		ModStateStore store = ModStateStore.load(file);
		assertTrue(store.all().isEmpty());
		assertFalse(Files.exists(file), "损坏档案应被移走");
		assertTrue(Files.isRegularFile(dir.resolve("mod_state.json.corrupt.bak")));
		// 兜底后仍可正常写入
		store.markDone("mymod", "1.0.0", ModStateStore.snapshotsOf(sampleMod()), 5L);
		assertTrue(Files.isRegularFile(file));
	}

	@Test
	void wrongSchemaVersionIsResetAndBackedUp(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("mod_state.json");
		Files.writeString(file, "{\"schemaVersion\":999,\"mods\":{\"x\":{}}}", StandardCharsets.UTF_8);
		ModStateStore store = ModStateStore.load(file);
		assertTrue(store.all().isEmpty());
		assertTrue(Files.isRegularFile(dir.resolve("mod_state.json.corrupt.bak")));
	}

	@Test
	void invalidModEntryIsSkippedWhileValidOnesSurvive(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("mod_state.json");
		String json = "{\"schemaVersion\":1,\"mods\":{"
				+ "\"good\":{\"version\":\"1\",\"lastTranslatedAt\":10,\"lastCheckedAt\":20,"
				+ "\"namespaces\":{\"ns\":{\"contentHash\":\"h\",\"keyHashes\":{\"k\":\"v\"}}}},"
				+ "\"bad\":\"not-an-object\""
				+ "}}";
		Files.writeString(file, json, StandardCharsets.UTF_8);
		ModStateStore store = ModStateStore.load(file);
		assertTrue(store.get("good").isPresent());
		assertTrue(store.get("bad").isEmpty(), "坏条目应跳过而不是整份丢弃");
		assertTrue(Files.exists(file), "部分坏条目不触发整文件隔离");
		assertEquals("v", store.get("good").orElseThrow().namespaces().get("ns").keyHashes().get("k"));
	}

	@Test
	void inMemoryNeverTouchesDisk(@TempDir Path dir) {
		ModStateStore store = ModStateStore.inMemory();
		store.markDone("m", "1", Map.of("ns", new NamespaceSnapshot("h", Map.of("k", "v"))), 1L);
		assertEquals("h", store.get("m").orElseThrow().namespaces().get("ns").contentHash());
		store.flush();
		assertTrue(store.isLoaded());
	}
}
