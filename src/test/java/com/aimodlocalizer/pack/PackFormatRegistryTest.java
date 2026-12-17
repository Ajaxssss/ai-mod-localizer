package com.aimodlocalizer.pack;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link PackFormatRegistry} 版本→格式注册表测试。 */
class PackFormatRegistryTest {

	@Test
	void modernVersions() {
		assertEquals(Optional.of(new PackFormatSpec.Modern(104, 0, 104, 0)), PackFormatRegistry.find("26.4"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(97, 1, 97, 1)), PackFormatRegistry.find("26.3"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(88, 0, 88, 0)), PackFormatRegistry.find("26.2"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(84, 0, 84, 0)), PackFormatRegistry.find("26.1"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(84, 0, 84, 0)), PackFormatRegistry.find("26.1.1"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(84, 0, 84, 0)), PackFormatRegistry.find("26.1.2"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(75, 0, 75, 0)), PackFormatRegistry.find("1.21.11"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(69, 0, 69, 0)), PackFormatRegistry.find("1.21.9"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(69, 0, 69, 0)), PackFormatRegistry.find("1.21.10"));
		assertInstanceOf(PackFormatSpec.Modern.class, PackFormatRegistry.find("26.4").orElseThrow());
	}

	@Test
	void legacyVersions() {
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(64)), PackFormatRegistry.find("1.21.8"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(64)), PackFormatRegistry.find("1.21.7"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(63)), PackFormatRegistry.find("1.21.6"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(55)), PackFormatRegistry.find("1.21.5"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(46)), PackFormatRegistry.find("1.21.4"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(34)), PackFormatRegistry.find("1.21.1"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(34)), PackFormatRegistry.find("1.21"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(42)), PackFormatRegistry.find("1.21.2"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(42)), PackFormatRegistry.find("1.21.3"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(32)), PackFormatRegistry.find("1.20.5"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(32)), PackFormatRegistry.find("1.20.6"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(22)), PackFormatRegistry.find("1.20.3"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(22)), PackFormatRegistry.find("1.20.4"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(18)), PackFormatRegistry.find("1.20.2"));
		assertEquals(Optional.of(PackFormatSpec.Legacy.of(15)), PackFormatRegistry.find("1.20.1"));
		assertInstanceOf(PackFormatSpec.Legacy.class, PackFormatRegistry.find("1.21.1").orElseThrow());
		PackFormatSpec.Legacy legacy = (PackFormatSpec.Legacy) PackFormatRegistry.find("1.21.1").orElseThrow();
		assertEquals(34, legacy.packFormat());
		assertEquals(34, legacy.supportedFormatsMin());
		assertEquals(34, legacy.supportedFormatsMax());
	}

	@Test
	void patchVersionsOf26xFallBackToMajorMinor() {
		// 26.4.1 → 回退到 26.4
		assertEquals(PackFormatRegistry.find("26.4"), PackFormatRegistry.find("26.4.1"));
		assertEquals(Optional.of(new PackFormatSpec.Modern(104, 0, 104, 0)), PackFormatRegistry.find("26.4.1"));
		// 26.3.7 → 回退到 26.3
		assertEquals(PackFormatRegistry.find("26.3"), PackFormatRegistry.find("26.3.7"));
		// 26.1.5 → 回退到 26.1
		assertEquals(Optional.of(new PackFormatSpec.Modern(84, 0, 84, 0)), PackFormatRegistry.find("26.1.5"));
		// 非 26.x 的补丁串不做前缀回退（不瞎猜）
		assertTrue(PackFormatRegistry.find("1.21.11.1").isEmpty());
	}

	@Test
	void unknownOrBlankVersionsReturnEmpty() {
		assertTrue(PackFormatRegistry.find("1.19.4").isEmpty());
		assertTrue(PackFormatRegistry.find("1.22").isEmpty());
		assertTrue(PackFormatRegistry.find("26.5").isEmpty());
		assertTrue(PackFormatRegistry.find("27.0").isEmpty());
		assertTrue(PackFormatRegistry.find("26").isEmpty());
		assertTrue(PackFormatRegistry.find("").isEmpty());
		assertTrue(PackFormatRegistry.find("   ").isEmpty());
		assertTrue(PackFormatRegistry.find(null).isEmpty());
		assertTrue(PackFormatRegistry.find("not-a-version").isEmpty());
	}

	@Test
	void trimsWhitespaceAroundVersion() {
		assertEquals(Optional.of(new PackFormatSpec.Modern(104, 0, 104, 0)), PackFormatRegistry.find(" 26.4 "));
	}
}
