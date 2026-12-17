package com.aimodlocalizer.pack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minecraft 版本 → 资源包格式 的独立注册表（client 侧数据；纯 Java，可单测）。
 *
 * <p>数据来源：Minecraft 各版本资源包格式号（已由技术顾问核对）。{@code find} 做<b>精确匹配</b>；
 * 对于 26.x 的补丁版本（如 {@code 26.4.1}）允许回退到 {@code 26.4}（取前两段 {@code 26.<minor>} 前缀查找），
 * 因为补丁版本不会改变资源包格式号。其他未知版本返回 {@link Optional#empty()}——不瞎猜，由客户端适配层用运行时
 * {@code PackFormat} 兜底并记 WARN。</p>
 */
public final class PackFormatRegistry {

	private static final Map<String, PackFormatSpec> BY_VERSION = buildTable();

	private PackFormatRegistry() {
	}

	private static Map<String, PackFormatSpec> buildTable() {
		Map<String, PackFormatSpec> m = new LinkedHashMap<>();
		// 旧版格式（≤ 64）：pack_format + supported_formats:[n, n]
		m.put("1.20.1", PackFormatSpec.Legacy.of(15));
		m.put("1.20.2", PackFormatSpec.Legacy.of(18));
		m.put("1.20.3", PackFormatSpec.Legacy.of(22));
		m.put("1.20.4", PackFormatSpec.Legacy.of(22));
		m.put("1.20.5", PackFormatSpec.Legacy.of(32));
		m.put("1.20.6", PackFormatSpec.Legacy.of(32));
		m.put("1.21", PackFormatSpec.Legacy.of(34));
		m.put("1.21.1", PackFormatSpec.Legacy.of(34));
		m.put("1.21.2", PackFormatSpec.Legacy.of(42));
		m.put("1.21.3", PackFormatSpec.Legacy.of(42));
		m.put("1.21.4", PackFormatSpec.Legacy.of(46));
		m.put("1.21.5", PackFormatSpec.Legacy.of(55));
		m.put("1.21.6", PackFormatSpec.Legacy.of(63));
		m.put("1.21.7", PackFormatSpec.Legacy.of(64));
		m.put("1.21.8", PackFormatSpec.Legacy.of(64));
		// 新版格式（带次版本）：min_format / max_format
		m.put("1.21.9", modern(69, 0));
		m.put("1.21.10", modern(69, 0));
		m.put("1.21.11", modern(75, 0));
		m.put("26.1", modern(84, 0));
		m.put("26.1.1", modern(84, 0));
		m.put("26.1.2", modern(84, 0));
		m.put("26.2", modern(88, 0));
		m.put("26.3", modern(97, 1));
		m.put("26.4", modern(104, 0));
		return m;
	}

	private static PackFormatSpec.Modern modern(int major, int minor) {
		return new PackFormatSpec.Modern(major, minor, major, minor);
	}

	/**
	 * 按 Minecraft 版本名查找资源包格式。
	 *
	 * @param minecraftVersion 版本名，例如 {@code "26.4"}、{@code "1.21.1"}；null/空白返回 empty
	 * @return 匹配的格式描述；未知版本返回 {@link Optional#empty()}
	 */
	public static Optional<PackFormatSpec> find(String minecraftVersion) {
		if (minecraftVersion == null) {
			return Optional.empty();
		}
		String version = minecraftVersion.trim();
		if (version.isEmpty()) {
			return Optional.empty();
		}
		PackFormatSpec exact = BY_VERSION.get(version);
		if (exact != null) {
			return Optional.of(exact);
		}
		// 26.x 补丁版本回退：例如 "26.4.1" → "26.4"；只对 26.<minor> 形式生效，避免把 1.21.x 猜错
		if (version.startsWith("26.")) {
			String[] parts = version.split("\\.");
			if (parts.length > 2) {
				String fallbackKey = parts[0] + "." + parts[1];
				PackFormatSpec fallback = BY_VERSION.get(fallbackKey);
				if (fallback != null) {
					return Optional.of(fallback);
				}
			}
		}
		return Optional.empty();
	}

	/** 返回注册表收录的全部版本名（按插入顺序，供调试/日志使用）。 */
	public static Iterable<String> knownVersions() {
		return List.copyOf(BY_VERSION.keySet());
	}
}
