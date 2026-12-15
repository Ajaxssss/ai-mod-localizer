package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.model.ModInput;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.TranslationStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 测试夹具工具：在 @TempDir 下造目录 / jar / zipfs 夹具，全部只依赖标准库。 */
final class TestFixtures {

	private TestFixtures() {
	}

	/** 在 root 下写入 UTF-8 文本文件（自动创建父目录）。 */
	static Path write(Path root, String relative, String content) {
		return writeBytes(root, relative, content.getBytes(StandardCharsets.UTF_8));
	}

	/** 在 root 下写入原始字节文件（自动创建父目录）。 */
	static Path writeBytes(Path root, String relative, byte[] content) {
		try {
			Path file = root.resolve(relative);
			if (file.getParent() != null) {
				Files.createDirectories(file.getParent());
			}
			Files.write(file, content);
			return file;
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	/** 以 UTF-8 字节表示字符串。 */
	static byte[] utf8(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	/** 构造一个 PATH 来源的扫描输入（测试用默认元数据）。 */
	static ModInput mod(String id, Path... roots) {
		return mod(id, List.of(roots), "PATH", null);
	}

	/** 构造一个指定来源的扫描输入。 */
	static ModInput mod(String id, List<Path> roots, String originKind, String containingModId) {
		return new ModInput(id, id + " name", "1.0.0", "fabric", "UNIVERSAL", "", "", List.of("tester"), null,
				originKind, containingModId, roots);
	}

	/**
	 * 在 jar 路径上创建一个 zip 文件并写入给定条目（key 为 zip 内相对路径）。
	 * 返回前关闭本测试自己打开的 FileSystem。
	 */
	static void createJar(Path jar, Map<String, byte[]> entries) {
		try (FileSystem fs = FileSystems.newFileSystem(jar, Map.of("create", "true"))) {
			for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
				Path target = fs.getPath(entry.getKey());
				if (target.getParent() != null) {
					Files.createDirectories(target.getParent());
				}
				Files.write(target, entry.getValue());
			}
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	/** 构造一个只用于测试状态聚合的最小 NamespaceInfo（entries 为空，计数按参数填充）。 */
	static NamespaceInfo namespace(TranslationStatus status, int englishKeys, int translatedKeys) {
		int untranslated = englishKeys - translatedKeys;
		double coverage = englishKeys == 0 ? 0.0 : translatedKeys / (double) englishKeys;
		return new NamespaceInfo("ns_" + status.name().toLowerCase(), List.of(),
				status != TranslationStatus.NO_ENGLISH && status != TranslationStatus.NO_LANGUAGE_FILES, true,
				englishKeys, translatedKeys, untranslated, 0, 0, 0, 0, coverage, status);
	}
}
