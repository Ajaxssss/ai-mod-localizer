package com.aimodlocalizer.scanner.model;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * 扫描输入：一个已加载 Mod 的元数据与资源根路径（纯 Java，不依赖 Fabric Loader，便于单测）。
 *
 * <p>由 Fabric 适配层 {@code com.aimodlocalizer.scanner.ModScanner} 从 {@code ModContainer} 映射而来；
 * 单测也可以直接构造它。{@code rootPaths} 在开发环境是目录，在生产单 jar / 嵌套 jar 中是
 * ZipFileSystem 的根 Path，内核只做只读访问、不关闭其 FileSystem。</p>
 *
 * @param id               Mod id
 * @param name             Mod 显示名（缺失时回退为 id）
 * @param version          版本字符串
 * @param metadataType     元数据类型（如 {@code fabric}、{@code builtin}）
 * @param environment      环境（{@code CLIENT} / {@code SERVER} / {@code UNIVERSAL}）
 * @param description      描述
 * @param license          许可证（多个用逗号连接，缺失为空串）
 * @param authors          作者名列表
 * @param iconPath         图标资源路径；没有时为 {@code null}
 * @param originKind       来源类型（{@code PATH} / {@code NESTED} / {@code UNKNOWN}）
 * @param containingModId  若为嵌套 jar 的子 Mod，则为父 Mod id；否则为 {@code null}
 * @param rootPaths        资源根路径（只读）
 */
public record ModInput(
		String id,
		String name,
		String version,
		String metadataType,
		String environment,
		String description,
		String license,
		List<String> authors,
		String iconPath,
		String originKind,
		String containingModId,
		List<Path> rootPaths) {

	public ModInput {
		Objects.requireNonNull(id, "id");
		name = name == null ? id : name;
		version = version == null ? "" : version;
		metadataType = metadataType == null ? "" : metadataType;
		environment = environment == null ? "" : environment;
		description = description == null ? "" : description;
		license = license == null ? "" : license;
		authors = authors == null ? List.of() : List.copyOf(authors);
		originKind = originKind == null ? "" : originKind;
		rootPaths = rootPaths == null ? List.of() : List.copyOf(rootPaths);
	}
}
