package com.aimodlocalizer.pack;

import com.aimodlocalizer.AiModLocalizer;

import net.minecraft.SharedConstants;
import net.minecraft.WorldVersion;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackFormat;

import java.util.Optional;

/**
 * 客户端侧当前资源包格式解析：
 * <ol>
 *   <li>优先用 {@code SharedConstants.getCurrentVersion().name()} 查 {@link PackFormatRegistry}（精确匹配 + 26.x 补丁前缀回退）；</li>
 *   <li>注册表未收录时，用当前版本的运行时 {@code packVersion(PackType.CLIENT_RESOURCES)}（{@link PackFormat#major()} / {@link PackFormat#minor()}）
 *       构造 {@code Modern} 规格兜底，并打一条 WARN（明确标注「注册表未收录该版本，按运行时 PackFormat 兜底」）。</li>
 * </ol>
 */
public final class PackFormatProvider {

	private PackFormatProvider() {
	}

	/**
	 * 解析结果。
	 *
	 * @param spec               资源包格式规格
	 * @param minecraftVersion   运行时版本名（如 {@code 26.4}）
	 * @param fallbackToRuntime  是否走了运行时 PackFormat 兜底（注册表未收录该版本）
	 */
	public record Resolved(PackFormatSpec spec, String minecraftVersion, boolean fallbackToRuntime) {
	}

	/** 解析当前运行中的 Minecraft 版本对应的资源包格式。 */
	public static Resolved resolveCurrent() {
		WorldVersion version = SharedConstants.getCurrentVersion();
		String name = version == null ? "" : String.valueOf(version.name());
		Optional<PackFormatSpec> known = PackFormatRegistry.find(name);
		if (known.isPresent()) {
			PackFormatSpec spec = known.get();
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack format | version={} spec={} fallback=false", name, describe(spec));
			return new Resolved(spec, name, false);
		}

		int major = 0;
		int minor = 0;
		if (version != null) {
			PackFormat runtimeFormat = version.packVersion(PackType.CLIENT_RESOURCES);
			if (runtimeFormat != null) {
				major = runtimeFormat.major();
				minor = runtimeFormat.minor();
			}
		}
		PackFormatSpec.Modern fallback = new PackFormatSpec.Modern(Math.max(1, major), Math.max(0, minor), Math.max(1, major), Math.max(0, minor));
		AiModLocalizer.LOGGER.warn("[AI Mod Localizer] pack format | 注册表未收录该版本，按运行时 PackFormat 兜底: version={} min=[{},{}] max={} fallback=true",
				name, fallback.minMajor(), fallback.minMinor(), fallback.maxMajor());
		return new Resolved(fallback, name, true);
	}

	private static String describe(PackFormatSpec spec) {
		if (spec instanceof PackFormatSpec.Modern m) {
			return "Modern(min=[" + m.minMajor() + "," + m.minMinor() + "], max=" + m.maxMajor() + ")";
		}
		if (spec instanceof PackFormatSpec.Legacy l) {
			return "Legacy(pack_format=" + l.packFormat() + ", supported=[" + l.supportedFormatsMin() + "," + l.supportedFormatsMax() + "])";
		}
		return String.valueOf(spec);
	}
}
