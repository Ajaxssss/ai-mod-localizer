package com.aimodlocalizer.scanner;

import com.aimodlocalizer.scanner.model.ModInput;
import com.aimodlocalizer.scanner.model.ScanIssue;
import com.aimodlocalizer.scanner.model.ScanResult;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.fabricmc.loader.api.metadata.Person;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Fabric 适配层：把 Fabric Loader 中已加载的 Mod 容器映射为纯 Java 的 {@link ModInput}，
 * 再交给 {@link ScanEngine} 扫描。
 *
 * <ul>
 *   <li>数据来源：{@code FabricLoader.getInstance().getAllMods()}（包含普通 mod、fabricloader、内置
 *       {@code minecraft}/{@code java}、fabric-api 各模块以及嵌套 jar 的子 mod）；</li>
 *   <li>不读取资源包，不自己打开/关闭任何 jar 的 FileSystem —— {@code getRootPaths()} 给出的 Path
 *       （开发环境目录、生产环境 ZipFileSystem 根）直接交给 {@link LanguageExtractor} 只读访问；</li>
 *   <li>整体以及单个容器的映射都有 try/catch 保底：极端情况下返回空结果 + issue，绝不让游戏崩溃。</li>
 * </ul>
 */
public final class ModScanner {

	/**
	 * 扫描当前 Fabric Loader 中已加载的全部 Mod。
	 *
	 * @return 统一的扫描结果（mods 按 id 升序）；不会抛出异常
	 */
	public ScanResult scan() {
		long startNanos = System.nanoTime();
		List<ModInput> inputs = new ArrayList<>();
		List<ScanIssue> adapterIssues = new ArrayList<>();

		try {
			Collection<ModContainer> containers = FabricLoader.getInstance().getAllMods();
			if (containers != null) {
				for (ModContainer container : containers) {
					if (container == null) {
						continue;
					}
					try {
						inputs.add(toInput(container));
					} catch (Exception e) {
						String modId = "<unknown>";
						try {
							modId = container.getMetadata().getId();
						} catch (Exception ignored) {
							// 连 id 都拿不到时使用占位符
						}
						adapterIssues.add(new ScanIssue(modId, null, null, "无法读取 Mod 元数据，已跳过该容器: " + describe(e)));
					}
				}
			}
		} catch (Throwable t) {
			adapterIssues.add(new ScanIssue("ai_mod_localizer", null, null, "枚举已加载 Mod 失败: " + describe(t)));
			return ScanResult.empty(elapsedMillis(startNanos), adapterIssues);
		}

		ScanResult engineResult;
		try {
			engineResult = new ScanEngine().scan(inputs);
		} catch (Throwable t) {
			adapterIssues.add(new ScanIssue("ai_mod_localizer", null, null, "扫描引擎发生异常: " + describe(t)));
			return ScanResult.empty(elapsedMillis(startNanos), adapterIssues);
		}

		List<ScanIssue> allIssues;
		if (adapterIssues.isEmpty()) {
			allIssues = engineResult.allIssues();
		} else {
			List<ScanIssue> merged = new ArrayList<>(adapterIssues);
			merged.addAll(engineResult.allIssues());
			allIssues = List.copyOf(merged);
		}
		return new ScanResult(
				engineResult.mods(),
				engineResult.modCount(),
				engineResult.modsWithLanguage(),
				engineResult.namespaceCount(),
				engineResult.totalEnglishKeys(),
				engineResult.totalTranslatedKeys(),
				engineResult.totalUntranslatedKeys(),
				engineResult.overallCoverage(),
				allIssues,
				elapsedMillis(startNanos));
	}

	/** 把单个 {@link ModContainer} 映射为 {@link ModInput}；元数据字段缺失时使用安全回退值。 */
	private static ModInput toInput(ModContainer container) {
		ModMetadata meta = container.getMetadata();
		ModOrigin origin = container.getOrigin();
		ModOrigin.Kind kind = origin == null ? null : origin.getKind();
		String originKind = kind == null ? ModOrigin.Kind.UNKNOWN.name() : kind.name();

		String containingModId = null;
		if (kind == ModOrigin.Kind.NESTED) {
			try {
				// 仅 NESTED 时 getContainingMod() 才有意义
				containingModId = container.getContainingMod().map(c -> c.getMetadata().getId()).orElse(null);
			} catch (Exception ignored) {
				containingModId = null;
			}
		}

		List<Path> roots = container.getRootPaths();
		if (roots == null) {
			roots = List.of();
		}

		List<String> authors = new ArrayList<>();
		try {
			Collection<Person> persons = meta.getAuthors();
			if (persons != null) {
				for (Person person : persons) {
					if (person != null && person.getName() != null) {
						authors.add(person.getName());
					}
				}
			}
		} catch (Exception ignored) {
			// 作者信息缺失不影响扫描
		}

		String license = "";
		try {
			Collection<String> licenses = meta.getLicense();
			if (licenses != null && !licenses.isEmpty()) {
				license = String.join(", ", licenses);
			}
		} catch (Exception ignored) {
			// 许可证缺失不影响扫描
		}

		String iconPath = null;
		try {
			iconPath = meta.getIconPath(128).orElse(null);
		} catch (Exception ignored) {
			iconPath = null;
		}

		String id = meta.getId();
		String name = meta.getName() == null ? id : meta.getName();
		String version = meta.getVersion() == null ? "" : meta.getVersion().getFriendlyString();
		String metadataType = meta.getType() == null ? "" : meta.getType();
		String environment = meta.getEnvironment() == null ? "" : meta.getEnvironment().name();
		String description = meta.getDescription() == null ? "" : meta.getDescription();

		return new ModInput(id, name, version, metadataType, environment, description, license, authors, iconPath,
				originKind, containingModId, roots);
	}

	private static long elapsedMillis(long startNanos) {
		return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		return text.length() > 300 ? text.substring(0, 300) + "…" : text;
	}
}
