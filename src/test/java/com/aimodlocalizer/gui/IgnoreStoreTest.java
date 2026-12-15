package com.aimodlocalizer.gui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link IgnoreStore} 的临时/永久忽略、unignore 与落盘 round-trip 测试。 */
class IgnoreStoreTest {

	@Test
	void permanentIgnoreRoundTrip(@TempDir Path dir) {
		Path file = dir.resolve("ignored_mods.json");
		IgnoreStore store = IgnoreStore.load(file);
		assertFalse(store.isIgnored("modA"));
		store.permanentIgnore("modA");
		store.permanentIgnore(Set.of("modB", "modC"));
		assertTrue(Files.isRegularFile(file));
		assertTrue(store.isIgnored("modA"));
		assertTrue(store.isIgnored("modC"));

		IgnoreStore reloaded = IgnoreStore.load(file);
		assertTrue(reloaded.isIgnored("modA"));
		assertTrue(reloaded.isIgnored("modB"));
		assertTrue(reloaded.isIgnored("modC"));
		assertFalse(reloaded.isIgnored("modD"));
	}

	@Test
	void temporaryIgnoreIsSessionOnlyAndNotPersisted(@TempDir Path dir) {
		Path file = dir.resolve("ignored_mods.json");
		IgnoreStore store = IgnoreStore.load(file);
		store.temporaryIgnore(Set.of("modX"));
		assertTrue(store.isIgnored("modX"));
		assertFalse(Files.exists(file));

		IgnoreStore reloaded = IgnoreStore.load(file);
		assertFalse(reloaded.isIgnored("modX"));
	}

	@Test
	void unignoreRemovesBothTemporaryAndPermanent(@TempDir Path dir) {
		Path file = dir.resolve("ignored_mods.json");
		IgnoreStore store = IgnoreStore.load(file);
		store.temporaryIgnore("modA");
		store.permanentIgnore("modB");
		assertTrue(store.isIgnored("modA"));
		assertTrue(store.isIgnored("modB"));

		store.unignore("modA");
		store.unignore("modB");
		assertFalse(store.isIgnored("modA"));
		assertFalse(store.isIgnored("modB"));
		assertFalse(IgnoreStore.load(file).isIgnored("modB"));
	}

	@Test
	void inMemoryStoreWorks() {
		IgnoreStore store = IgnoreStore.inMemory();
		store.temporaryIgnore("m1");
		store.permanentIgnore("m2");
		assertTrue(store.isIgnored("m1"));
		assertTrue(store.isIgnored("m2"));
		assertEquals(Set.of("m1"), store.temporaryIgnored());
		assertEquals(Set.of("m2"), store.permanentIgnored());
	}
}
