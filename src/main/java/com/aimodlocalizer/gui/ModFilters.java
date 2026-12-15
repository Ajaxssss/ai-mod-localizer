package com.aimodlocalizer.gui;

import com.aimodlocalizer.scanner.model.ModInfo;

import java.util.Set;

/**
 * Phase 5d（Y1）：内置/受保护对象过滤。
 *
 * <ul>
 *   <li>内置条目（{@code metadataType=builtin}：minecraft / java / fabricloader 等，或 id 命中黑名单）不参与自动化候选、
 *       不进询问屏/通知、不被自动翻译或清理——避免把 {@code minecraft 26.4} 的 8805 条原版英文当新 Mod 去翻并生成
 *       {@code assets/minecraft/lang/zh_cn.json} 覆盖官方中文；</li>
 *   <li>{@code minecraft}/{@code java}/{@code fabricloader} 命名空间禁止机译写入/清理（{@link #isProtectedNamespace}）。</li>
 * </ul>
 */
public final class ModFilters {

	private static final Set<String> BUILTIN_IDS = Set.of("minecraft", "java", "fabricloader");
	private static final Set<String> PROTECTED_NAMESPACES = Set.of("minecraft", "java", "fabricloader");

	private ModFilters() {
	}

	/** 是否内置 Mod（不参与自动化：不询问、不自动翻译、不清理）。 */
	public static boolean isBuiltin(ModInfo mod) {
		if (mod == null) {
			return true;
		}
		String type = mod.metadataType();
		if (type != null && type.equalsIgnoreCase("builtin")) {
			return true;
		}
		String id = mod.id();
		return id != null && (BUILTIN_IDS.contains(id) || id.startsWith("fabricloader"));
	}

	/** 受保护命名空间：禁止机译写入 zh_cn.ai.json 与自动清理（原版/运行时资源）。 */
	public static boolean isProtectedNamespace(String namespace) {
		return namespace != null && PROTECTED_NAMESPACES.contains(namespace);
	}
}
