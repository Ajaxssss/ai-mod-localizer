package com.aimodlocalizer.gui;

import com.aimodlocalizer.gui.ModDiffs.ModDiff;
import com.aimodlocalizer.gui.ModDiffs.State;
import com.aimodlocalizer.gui.ModStateStore.ModRecord;
import com.aimodlocalizer.scanner.model.ModInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M3：四类 diff（NEW / UPDATED / VERSION_ONLY / UP_TO_DATE）+ 增/改/删/namespace 增删/仅删除特例。 */
class ModDiffsTest {

	private static ModRecord baselineOf(ModInfo mod, String version) {
		return new ModRecord(version, 100L, 100L, ModStateStore.snapshotsOf(mod));
	}

	@Test
	void noBaselineIsNewWithAllKeysAdded() {
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.jar("k2", "Two", "二")));
		ModDiff d = ModDiffs.diff(mod, null);
		assertEquals(State.NEW, d.state());
		assertEquals(List.of("k1", "k2"), d.added());
		assertTrue(d.modified().isEmpty());
		assertTrue(d.removed().isEmpty());
		assertEquals(List.of("m"), d.namespacesAdded());
		assertFalse(d.versionChanged());
		assertTrue(d.contentChanged());
	}

	@Test
	void identicalModIsUpToDate() {
		ModInfo mod = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One")));
		ModDiff d = ModDiffs.diff(mod, baselineOf(mod, "1.0"));
		assertEquals(State.UP_TO_DATE, d.state());
		assertFalse(d.contentChanged());
		assertFalse(d.versionChanged());
		assertTrue(d.added().isEmpty() && d.modified().isEmpty() && d.removed().isEmpty());
	}

	@Test
	void versionOnlyChangeIsDetectedWithoutContentChange() {
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One")));
		ModInfo upd = TestMods.mod("m", "1.1", TestMods.ns("m", TestMods.en("k1", "One")));
		ModDiff d = ModDiffs.diff(upd, baselineOf(old, "1.0"));
		assertEquals(State.VERSION_ONLY, d.state());
		assertTrue(d.versionChanged());
		assertEquals("1.0", d.fromVersion());
		assertEquals("1.1", d.toVersion());
		assertFalse(d.contentChanged());
	}

	@Test
	void addedModifiedRemovedKeysAreClassified() {
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m",
				TestMods.en("keep", "Keep"), TestMods.en("changed", "Old text"), TestMods.en("gone", "Gone")));
		ModInfo upd = TestMods.mod("m", "1.1", TestMods.ns("m",
				TestMods.en("keep", "Keep"), TestMods.en("changed", "New text"), TestMods.en("newkey", "New")));
		ModDiff d = ModDiffs.diff(upd, baselineOf(old, "1.0"));
		assertEquals(State.UPDATED, d.state());
		assertEquals(List.of("newkey"), d.added());
		assertEquals(List.of("changed"), d.modified());
		assertEquals(List.of("gone"), d.removed());
		assertTrue(d.namespacesAdded().isEmpty());
		assertTrue(d.namespacesRemoved().isEmpty());
		assertTrue(d.versionChanged());
		assertEquals("+1 新增 ~1 修改 -1 删除", d.brief());
		assertFalse(d.isDeletionOnly());
	}

	@Test
	void deletionOnlyUpdateIsSpecialCased() {
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		ModInfo upd = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One")));
		ModDiff d = ModDiffs.diff(upd, baselineOf(old, "1.0"));
		assertEquals(State.UPDATED, d.state());
		assertEquals(List.of("k2"), d.removed());
		assertTrue(d.isDeletionOnly(), "只有删除（无新增/修改/新 ns）应走静默清理");
		assertFalse(d.versionChanged());
	}

	@Test
	void namespaceAddedAddsAllItsKeysAndNamespaceRemovedRemovesOldKeys() {
		ModInfo old = TestMods.mod("m", "1.0",
				TestMods.ns("a", TestMods.en("a1", "A1")),
				TestMods.ns("oldns", TestMods.en("o1", "O1"), TestMods.en("o2", "O2")));
		ModInfo upd = TestMods.mod("m", "1.0",
				TestMods.ns("a", TestMods.en("a1", "A1")),
				TestMods.ns("newns", TestMods.en("n1", "N1")));
		ModDiff d = ModDiffs.diff(upd, baselineOf(old, "1.0"));
		assertEquals(State.UPDATED, d.state());
		assertEquals(List.of("newns"), d.namespacesAdded());
		assertEquals(List.of("oldns"), d.namespacesRemoved());
		assertEquals(List.of("n1"), d.added());
		assertEquals(List.of("o1", "o2"), d.removed());
		assertFalse(d.isDeletionOnly());
	}

	@Test
	void modifiedKeysByNamespaceUsesSourceHashNotPresence() {
		ModInfo old = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.en("k2", "Two")));
		ModInfo upd = TestMods.mod("m", "1.0", TestMods.ns("m", TestMods.en("k1", "One"), TestMods.en("k2", "Two changed")));
		java.util.Map<String, java.util.Set<String>> mod = ModDiffs.modifiedKeysByNamespace(upd, baselineOf(old, "1.0"));
		assertEquals(java.util.Set.of("k2"), mod.get("m"));
		assertTrue(ModDiffs.modifiedKeysByNamespace(old, baselineOf(old, "1.0")).isEmpty());
	}
}
